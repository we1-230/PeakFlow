package com.zhou.peakflow.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

@Data
public class DashboardStatsVo {
    private Long userTotal;

    private Long userActive;

    private Long userBanned;

    private Long productTotal;

    private Long seckillTotal;

    private Long categoryTotal;

    private Long orderTotal;

    private BigDecimal gmv;

    private Long todayOrders;

    private BigDecimal todayGmv;

    private List<OrderStatusDist> orderStatusDist;

    private List<TrendItem> trend7;

    @Data
    public static class OrderStatusDist {
        private Integer status;
        private String statusDesc;
        private Long count;
    }

    @Data
    public static class TrendItem {
        private String date;
        private Long count;
        private BigDecimal amount;
    }
}
