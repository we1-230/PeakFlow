package com.zhou.peakflow.dto.refund;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import javax.validation.constraints.Size;

@Data
@Schema(description = "申请退款/售后入参")
public class ApplyRefundDto {
    @Schema(description = "订单ID", example = "1001")
    private Long orderId;

    @Size(max = 200, message = "退款原因不能超过200字")
    @Schema(description = "退款原因", example = "拍错了，不想要了")
    private String reason;

    @Size(max = 64, message = "退货物流公司名称不能超过64字")
    @Schema(description = "退货物流公司（售后退货必填）", example = "顺丰速运")
    private String returnLogisticsCompany;

    @Size(max = 64, message = "退货物流单号不能超过64字")
    @Schema(description = "退货物流单号（售后退货必填）", example = "SF1234567890123")
    private String returnTrackingNo;
}
