package com.zhou.peakflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeckillResultVo {
    private Integer status;

    private Long orderId;

    private String orderNo;

    private String failReason;

    public static final int STATUS_WAITING = 0;
    public static final int STATUS_SUCCESS = 1;
    public static final int STATUS_FAIL = 2;

    public static SeckillResultVo waiting() {
        return SeckillResultVo.builder().status(STATUS_WAITING).build();
    }

    public static SeckillResultVo success(Long orderId, String orderNo) {
        return SeckillResultVo.builder()
                .status(STATUS_SUCCESS)
                .orderId(orderId)
                .orderNo(orderNo)
                .build();
    }

    public static SeckillResultVo fail(String reason) {
        return SeckillResultVo.builder()
                .status(STATUS_FAIL)
                .failReason(reason)
                .build();
    }
}
