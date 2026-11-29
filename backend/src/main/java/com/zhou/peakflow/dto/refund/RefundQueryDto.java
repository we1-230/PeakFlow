package com.zhou.peakflow.dto.refund;

import com.zhou.peakflow.dto.page.PageRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "退款单查询入参")
public class RefundQueryDto extends PageRequest {
    @Schema(description = "订单号")
    private String orderNo;

    @Schema(description = "用户ID")
    private Long userId;

    @Schema(description = "退款状态")
    private Integer status;

    @Schema(description = "退款单号")
    private String refundNo;
}
