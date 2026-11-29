package com.zhou.peakflow.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@Data
@ConfigurationProperties(prefix = "order-risk")
public class OrderRiskProperties {
    private Integer maxUnpaidOrders = 5;

    private Integer abandonWindowDays = 7;

    private Integer abandonPerPenalty = 5;

    private Integer maxQuotaPenalty = 4;

    private Integer minUnpaidQuota = 1;

    public int resolveEffectiveQuota(int abandonCount) {
        int perPenalty = positiveOr(abandonPerPenalty, 5);
        int maxPenalty = positiveOr(maxQuotaPenalty, 4);
        int base = positiveOr(maxUnpaidOrders, 5);
        int minQuota = positiveOr(minUnpaidQuota, 1);

        int penalty = Math.min(abandonCount / perPenalty, maxPenalty);
        return Math.max(base - penalty, minQuota);
    }

    public int resolveAbandonWindowDays() {
        return positiveOr(abandonWindowDays, 7);
    }

    private int positiveOr(Integer value, int fallback) {
        return (value == null || value <= 0) ? fallback : value;
    }
}
