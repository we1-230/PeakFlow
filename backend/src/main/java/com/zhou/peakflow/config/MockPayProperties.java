package com.zhou.peakflow.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@Data
@ConfigurationProperties(prefix = "mock-pay")
public class MockPayProperties {
    private String secretKey;

    private String channel = "MOCK_PAY";

    private String cashierUrl;

    private String notifyUrl;

    private String returnUrl;

    private String refundUrl;

    private String refundNotifyUrl;

    private int failRate = 0;

    private int refundFailRate = 0;
}
