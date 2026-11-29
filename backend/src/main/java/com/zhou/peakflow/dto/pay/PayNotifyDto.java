package com.zhou.peakflow.dto.pay;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class PayNotifyDto {
    @JsonProperty("out_trade_no")
    private String outTradeNo;

    @JsonProperty("trade_no")
    private String tradeNo;

    private BigDecimal amount;

    private Integer status;

    private Long timestamp;

    private String sign;
}
