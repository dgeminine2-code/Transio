package com.transio.quota;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("transio.quota")
record QuotaProperties(Map<QuotaService.Metric, Long> limits,
                       Map<UUID, Map<QuotaService.Metric, Long>> userLimits,
                       @DefaultValue("DAY") Period userPeriod,
                       @DefaultValue("MONTH") Period budgetPeriod,
                       BigDecimal budgetVnd,
                       @DefaultValue("80") int warningPercent,
                       @DefaultValue("false") boolean paidEnabled,
                       @DefaultValue("30m") Duration reservationTtl,
                       List<Tariff> tariffs) {
    enum Period { DAY, MONTH }

    record Tariff(String provider, String model, String capability,
                  BigDecimal requestVnd, @DefaultValue("0") BigDecimal inputTokenVnd,
                  @DefaultValue("0") BigDecimal outputTokenVnd, @DefaultValue("0") BigDecimal characterVnd,
                  @DefaultValue("0") BigDecimal pageVnd, @DefaultValue("0") BigDecimal audioMillisVnd) {
        Tariff {
            if (provider == null || provider.isBlank() || model == null || model.isBlank()
                    || capability == null || capability.isBlank()) {
                throw new IllegalArgumentException("Invalid quota tariff identity");
            }
            for (var rate : new BigDecimal[]{requestVnd, inputTokenVnd, outputTokenVnd, characterVnd, pageVnd, audioMillisVnd}) {
                if (rate == null || rate.signum() < 0 || rate.scale() > 12 || rate.compareTo(BigDecimal.TEN.pow(12)) >= 0) {
                    throw new IllegalArgumentException("Invalid quota tariff rate");
                }
            }
        }
    }

    QuotaProperties {
        limits = limits == null ? Map.of() : Map.copyOf(limits);
        userLimits = userLimits == null ? Map.of() : Map.copyOf(userLimits);
        tariffs = tariffs == null ? List.of() : List.copyOf(tariffs);
        if (warningPercent < 1 || warningPercent > 100 || reservationTtl.isNegative() || reservationTtl.isZero()
                || reservationTtl.compareTo(Duration.ofDays(1)) > 0
                || (budgetVnd != null && (budgetVnd.signum() < 0 || budgetVnd.scale() > 6
                || budgetVnd.compareTo(BigDecimal.TEN.pow(24)) >= 0))) {
            throw new IllegalArgumentException("Invalid quota budget or reservation configuration");
        }
        validateLimits(limits);
        userLimits.values().forEach(QuotaProperties::validateLimits);
        var names = new HashSet<List<String>>();
        for (var tariff : tariffs) {
            if (!names.add(List.of(tariff.provider(), tariff.model(), tariff.capability()))) {
                throw new IllegalArgumentException("Duplicate quota tariff");
            }
        }
    }

    private static void validateLimits(Map<QuotaService.Metric, Long> limits) {
        if (limits.containsKey(QuotaService.Metric.COST_VND) || limits.values().stream().anyMatch(value -> value < 0)) {
            throw new IllegalArgumentException("Invalid user quota limit");
        }
    }
}
