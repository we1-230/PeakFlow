package com.zhou.peakflow.dto.order;

import javax.validation.constraints.Min;
import javax.validation.constraints.NotNull;
import lombok.Data;

@Data
public class UpdateOrderDto {
    @NotNull(message = "订单ID不能为空")
    @Min(value = 1, message = "订单ID无效")
    private Long id;

    private Integer status;

    private String trackingNo;

    private String logisticsCompany;

    private String remark;
}
