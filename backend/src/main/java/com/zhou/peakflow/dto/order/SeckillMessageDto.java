package com.zhou.peakflow.dto.order;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeckillMessageDto {
    private Long userId;

    private Long productId;

    private Long addressId;

    private String requestId;
}
