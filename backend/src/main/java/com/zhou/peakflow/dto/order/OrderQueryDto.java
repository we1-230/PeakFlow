package com.zhou.peakflow.dto.order;

import com.zhou.peakflow.dto.page.PageRequest;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
public class OrderQueryDto extends PageRequest {
    private String orderNo;

    private Long userId;

    private String userKeyword;

    private Integer status;

    private Integer orderType;

    private Integer isSeckill;

    private LocalDateTime createTimeStart;

    private LocalDateTime createTimeEnd;

    private BigDecimal amountStart;

    private BigDecimal amountEnd;
}
