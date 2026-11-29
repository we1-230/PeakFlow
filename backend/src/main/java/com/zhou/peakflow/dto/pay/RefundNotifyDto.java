package com.zhou.peakflow.dto.pay;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class RefundNotifyDto {
    @JsonProperty("out_refund_no")
    private String outRefundNo;

    @JsonProperty("refund_trade_no")
    private String refundTradeNo;

    @JsonProperty("out_trade_no")
    private String outTradeNo;

    @JsonProperty("refund_amount")
    private BigDecimal refundAmount;

    private Integer status;

    private String reason;

    private Long timestamp;

    private String sign;
}
