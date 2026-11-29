package com.zhou.peakflow.dto.order;

import lombok.Data;
import java.util.List;

@Data
public class CreateOrderDto {
    private Long addressId;

    private List<OrderItemDto> items;

    private String remark;

    @Data
    public static class OrderItemDto {
        private Long productId;

        private Integer quantity;
    }
}
