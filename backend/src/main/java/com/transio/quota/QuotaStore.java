package com.transio.quota;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class QuotaStore {
    record Window(UUID id, QuotaService.Metric metric, BigDecimal held, BigDecimal used) {}
    record Item(Window window, BigDecimal held) {}
    record KnownTokens(BigDecimal input, BigDecimal output) {}
    record Reservation(QuotaService.Ticket ticket, UUID requestId, String kind, String state,
                       QuotaService.Provider provider, boolean mayBill, Instant expiresAt) {}

    private final JdbcTemplate sql;

    QuotaStore(JdbcTemplate sql) {
        this.sql = sql;
    }

    boolean insert(QuotaService.Ticket ticket, UUID requestId, String kind, String state,
            QuotaService.Provider provider, Instant expires) {
        return sql.update("""
                insert into quota.reservations
                (user_id, operation_id, request_id, kind, state, provider, model, capability, may_bill, expires_at)
                values (?,?,?,?,?,?,?,?,?,?) on conflict do nothing
                """, ticket.userId(), ticket.operationId(), requestId, kind, state,
                provider == null ? null : provider.id(), provider == null ? null : provider.model(),
                provider == null ? null : provider.capability(), provider != null && provider.mayBill(), utc(expires)) == 1;
    }

    Optional<Reservation> lock(QuotaService.Ticket ticket) {
        return sql.query("""
                select * from quota.reservations where user_id=? and operation_id=? for update
                """, (row, n) -> reservation(row), ticket.userId(), ticket.operationId()).stream().findFirst();
    }

    Optional<Reservation> lockExpired(Instant now) {
        return sql.query("""
                select * from quota.reservations where state in ('HELD','IN_FLIGHT') and expires_at <= ?
                order by expires_at, operation_id limit 1 for update skip locked
                """, (row, n) -> reservation(row), utc(now)).stream().findFirst();
    }

    int activate(QuotaService.Ticket ticket, Instant now, Instant expires) {
        return sql.update("""
                update quota.reservations set state='IN_FLIGHT', expires_at=?
                where user_id=? and operation_id=? and state='HELD' and expires_at>?
                """, utc(expires), ticket.userId(), ticket.operationId(), utc(now));
    }

    void state(QuotaService.Ticket ticket, String state) {
        sql.update("update quota.reservations set state=? where user_id=? and operation_id=?",
                state, ticket.userId(), ticket.operationId());
    }

    Window ensureWindow(UUID user, QuotaService.Metric metric, QuotaService.Bounds bounds) {
        sql.update("""
                insert into quota.windows (id,user_id,metric,period_start,period_end)
                values (?,?,?,?,?) on conflict do nothing
                """, UUID.randomUUID(), user, metric.name(), utc(bounds.start()), utc(bounds.end()));
        return window(user, metric, bounds).orElseThrow();
    }

    Optional<Window> window(UUID user, QuotaService.Metric metric, QuotaService.Bounds bounds) {
        return sql.query("""
                select * from quota.windows where user_id is not distinct from cast(? as uuid)
                and metric=? and period_start=? and period_end=?
                """, (row, n) -> window(row), user, metric.name(), utc(bounds.start()), utc(bounds.end()))
                .stream().findFirst();
    }

    boolean hold(QuotaService.Ticket ticket, Window window, BigDecimal amount, BigDecimal limit) {
        if (sql.update("""
                update quota.windows set held_amount=held_amount+?
                where id=? and (cast(? as numeric) is null or used_amount+held_amount+? <= cast(? as numeric))
                """, amount, window.id(), limit, amount, limit) != 1) {
            return false;
        }
        sql.update("insert into quota.reservation_items (user_id,operation_id,window_id,held_amount) values (?,?,?,?)",
                ticket.userId(), ticket.operationId(), window.id(), amount);
        return true;
    }

    List<Item> items(QuotaService.Ticket ticket) {
        return sql.query("""
                select w.*, i.held_amount as item_held from quota.reservation_items i
                join quota.windows w on w.id=i.window_id
                where i.user_id=? and i.operation_id=? and not i.settled order by w.metric
                """, (row, n) -> new Item(window(row), row.getBigDecimal("item_held")),
                ticket.userId(), ticket.operationId());
    }

    void apply(QuotaService.Ticket ticket, Item item, BigDecimal amount) {
        sql.update("update quota.windows set held_amount=held_amount-?, used_amount=used_amount+? where id=?",
                item.held(), amount, item.window().id());
        sql.update("update quota.reservation_items set held_amount=0, settled=true where user_id=? and operation_id=? and window_id=?",
                ticket.userId(), ticket.operationId(), item.window().id());
    }

    boolean logged(QuotaService.Ticket ticket) {
        return Boolean.TRUE.equals(sql.queryForObject("""
                select exists(select 1 from quota.usage_logs where user_id=? and dispatch_id=?)
                """, Boolean.class, ticket.userId(), ticket.operationId()));
    }

    KnownTokens knownTokens(QuotaService.Ticket ticket) {
        return sql.query("""
                select input_tokens, output_tokens from quota.usage_logs where user_id=? and dispatch_id=?
                """, (row, n) -> new KnownTokens(row.getBigDecimal("input_tokens"), row.getBigDecimal("output_tokens")),
                ticket.userId(), ticket.operationId()).stream().findFirst().orElse(new KnownTokens(null, null));
    }

    void usage(QuotaService.Ticket ticket, QuotaService.Usage usage, BigDecimal estimate, String source) {
        int recorded = sql.update("""
                insert into quota.usage_logs (dispatch_id,user_id,status,failure_code,input_tokens,output_tokens,
                input_token_source,output_token_source,characters,pages,audio_millis,latency_millis,estimated_cost_vnd,cost_source)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                on conflict (dispatch_id) do update set status=excluded.status,failure_code=excluded.failure_code,
                input_tokens=coalesce(quota.usage_logs.input_tokens, excluded.input_tokens),
                output_tokens=coalesce(quota.usage_logs.output_tokens, excluded.output_tokens),
                input_token_source=coalesce(quota.usage_logs.input_token_source, excluded.input_token_source),
                output_token_source=coalesce(quota.usage_logs.output_token_source, excluded.output_token_source),
                characters=coalesce(quota.usage_logs.characters,excluded.characters),
                pages=coalesce(quota.usage_logs.pages,excluded.pages),
                audio_millis=coalesce(quota.usage_logs.audio_millis,excluded.audio_millis),
                latency_millis=coalesce(quota.usage_logs.latency_millis,excluded.latency_millis),
                estimated_cost_vnd=coalesce(quota.usage_logs.estimated_cost_vnd,excluded.estimated_cost_vnd),
                cost_source=case when quota.usage_logs.estimated_cost_vnd is null then excluded.cost_source
                    else quota.usage_logs.cost_source end
                where quota.usage_logs.user_id=excluded.user_id
                    and (quota.usage_logs.input_tokens is null or excluded.input_tokens is null
                        or quota.usage_logs.input_tokens=excluded.input_tokens)
                    and (quota.usage_logs.output_tokens is null or excluded.output_tokens is null
                        or quota.usage_logs.output_tokens=excluded.output_tokens)
                    and (quota.usage_logs.estimated_cost_vnd is null or excluded.estimated_cost_vnd is null
                        or quota.usage_logs.estimated_cost_vnd=excluded.estimated_cost_vnd)
                """, ticket.operationId(), ticket.userId(), usage.status().name(), usage.failureCode(),
                amount(usage.inputTokens()), amount(usage.outputTokens()), source(usage.inputTokens()),
                source(usage.outputTokens()), usage.characters(), usage.pages(), usage.audioMillis(),
                usage.latencyMillis(), estimate, source);
        if (recorded != 1) {
            throw new QuotaException(QuotaException.Code.INVALID_RESERVATION);
        }
    }

    List<QuotaService.ProviderTotals> providers(Instant from, Instant to) {
        return sql.query("""
                select r.provider, r.model, r.capability, count(*) as calls,
                count(*) filter (where l.status <> 'SUCCEEDED') as failures,
                sum(l.estimated_cost_vnd) as cost, count(*) filter (where l.cost_source='UNKNOWN') as unknown
                from quota.usage_logs l join quota.reservations r on r.user_id=l.user_id and r.operation_id=l.dispatch_id
                where l.created_at>=? and l.created_at<? group by r.provider,r.model,r.capability
                order by r.provider,r.model,r.capability
                """, (row, n) -> new QuotaService.ProviderTotals(row.getString("provider"), row.getString("model"),
                row.getString("capability"), row.getLong("calls"), row.getLong("failures"),
                row.getBigDecimal("cost"), row.getLong("unknown")), utc(from), utc(to));
    }

    private static Long amount(QuotaService.Count count) {
        return count == null ? null : count.amount();
    }

    private static String source(QuotaService.Count count) {
        return count == null ? null : count.source().name();
    }

    private static Window window(ResultSet row) throws SQLException {
        return new Window(row.getObject("id", UUID.class), QuotaService.Metric.valueOf(row.getString("metric")),
                row.getBigDecimal("held_amount"), row.getBigDecimal("used_amount"));
    }

    private static Reservation reservation(ResultSet row) throws SQLException {
        var ticket = new QuotaService.Ticket(row.getObject("user_id", UUID.class), row.getObject("operation_id", UUID.class));
        boolean mayBill = row.getBoolean("may_bill");
        String provider = row.getString("provider");
        return new Reservation(ticket, row.getObject("request_id", UUID.class), row.getString("kind"),
                row.getString("state"), provider == null ? null
                : new QuotaService.Provider(provider, row.getString("model"), row.getString("capability"), mayBill),
                mayBill, row.getObject("expires_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime utc(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }
}
