CREATE SCHEMA quota;

CREATE TABLE quota.windows (
    id uuid PRIMARY KEY,
    user_id uuid REFERENCES usr.accounts(id),
    metric text NOT NULL CHECK (metric IN ('REQUESTS', 'CHARACTERS', 'TOKENS', 'AUDIO_MILLIS', 'PAGES', 'COST_VND')),
    period_start timestamptz NOT NULL,
    period_end timestamptz NOT NULL CHECK (period_end > period_start),
    held_amount numeric(30,6) NOT NULL DEFAULT 0 CHECK (held_amount >= 0),
    used_amount numeric(30,6) NOT NULL DEFAULT 0 CHECK (used_amount >= 0),
    CHECK ((user_id IS NULL) = (metric = 'COST_VND')),
    UNIQUE NULLS NOT DISTINCT (user_id, metric, period_start, period_end)
);

CREATE TABLE quota.reservations (
    user_id uuid NOT NULL REFERENCES usr.accounts(id),
    operation_id uuid NOT NULL,
    request_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('REQUEST', 'DISPATCH')),
    state text NOT NULL CHECK (state IN ('HELD', 'IN_FLIGHT', 'RECONCILE', 'CLOSED')),
    provider text,
    model text,
    capability text,
    may_bill boolean NOT NULL DEFAULT false,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (user_id, operation_id),
    CHECK ((kind = 'DISPATCH' AND provider IS NOT NULL AND model IS NOT NULL AND capability IS NOT NULL)
        OR (kind = 'REQUEST' AND provider IS NULL AND model IS NULL AND capability IS NULL)),
    CHECK (kind = 'DISPATCH' OR NOT may_bill)
);
CREATE INDEX quota_reservations_expiry ON quota.reservations (expires_at)
    WHERE state IN ('HELD', 'IN_FLIGHT');
CREATE UNIQUE INDEX quota_dispatch_id ON quota.reservations(operation_id) WHERE kind = 'DISPATCH';

CREATE TABLE quota.reservation_items (
    user_id uuid NOT NULL,
    operation_id uuid NOT NULL,
    window_id uuid NOT NULL REFERENCES quota.windows(id),
    held_amount numeric(30,6) NOT NULL CHECK (held_amount >= 0),
    settled boolean NOT NULL DEFAULT false,
    PRIMARY KEY (user_id, operation_id, window_id),
    FOREIGN KEY (user_id, operation_id) REFERENCES quota.reservations(user_id, operation_id)
);

CREATE TABLE quota.usage_logs (
    dispatch_id uuid PRIMARY KEY,
    user_id uuid NOT NULL,
    status text NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED', 'CANCELLED', 'UNKNOWN')),
    failure_code text,
    input_tokens bigint CHECK (input_tokens >= 0),
    output_tokens bigint CHECK (output_tokens >= 0),
    input_token_source text CHECK (input_token_source IN ('MEASURED', 'PROVIDER_REPORTED', 'ESTIMATED')),
    output_token_source text CHECK (output_token_source IN ('MEASURED', 'PROVIDER_REPORTED', 'ESTIMATED')),
    characters bigint CHECK (characters >= 0),
    pages bigint CHECK (pages >= 0),
    audio_millis bigint CHECK (audio_millis >= 0),
    latency_millis bigint CHECK (latency_millis >= 0),
    estimated_cost_vnd numeric(30,6) CHECK (estimated_cost_vnd >= 0),
    cost_source text NOT NULL CHECK (cost_source IN ('UNKNOWN', 'NOT_BILLABLE', 'TARIFF_ESTIMATE', 'PROVIDER_ESTIMATE')),
    CHECK ((input_tokens IS NULL) = (input_token_source IS NULL)),
    CHECK ((output_tokens IS NULL) = (output_token_source IS NULL)),
    CHECK ((estimated_cost_vnd IS NULL) = (cost_source IN ('UNKNOWN', 'NOT_BILLABLE'))),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (user_id, dispatch_id) REFERENCES quota.reservations(user_id, operation_id)
);
CREATE INDEX quota_usage_user_created ON quota.usage_logs(user_id, created_at);
CREATE INDEX quota_reservations_provider ON quota.reservations(provider, model, capability)
    WHERE kind = 'DISPATCH';
