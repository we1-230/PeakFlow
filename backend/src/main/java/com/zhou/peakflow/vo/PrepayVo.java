package com.zhou.peakflow.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
@Schema(description = "发起支付响应")
public class PrepayVo {
    @Schema(description = "商户订单号")
    private String outTradeNo;

    @Schema(description = "业务订单号")
    private String orderNo;

    @Schema(description = "应付金额")
    private BigDecimal amount;

    @Schema(description = "支付渠道", example = "MOCK_PAY")
    private String payChannel;

    @Schema(description = "收银台地址")
    private String cashierUrl;
}
