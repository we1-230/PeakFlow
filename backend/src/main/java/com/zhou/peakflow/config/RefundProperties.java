package com.zhou.peakflow.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

@Component
@Data
@ConfigurationProperties(prefix = "refund")
public class RefundProperties {
    private BigDecimal autoAuditAmount = BigDecimal.ZERO;

    private Integer windowDays = 15;

    private Integer maxReasonLength = 200;

    private Integer maxRemarkLength = 200;

    private Integer retryDelayMinutes = 30;

    private Integer applyingTimeoutDays = 7;

    private Integer waitReturnTimeoutDays = 30;

    public int resolveRetryDelayMinutes() {
        return positiveOr(retryDelayMinutes, 30);
    }

    public int resolveApplyingTimeoutDays() {
        return positiveOr(applyingTimeoutDays, 7);
    }

    public int resolveWaitReturnTimeoutDays() {
        return positiveOr(waitReturnTimeoutDays, 30);
    }

    private int positiveOr(Integer value, int fallback) {
        return (value == null || value <= 0) ? fallback : value;
    }

    public boolean autoAuditEnabled() {
        return autoAuditAmount != null && autoAuditAmount.compareTo(BigDecimal.ZERO) > 0;
    }
}
