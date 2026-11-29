package com.zhou.peakflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderVo {
    private Long id;
    private String orderNo;
    private Long userId;
    private Long addressId;

    private AddressVo address;

    private BigDecimal totalAmount;
    private BigDecimal payAmount;
    private Integer status;
    private String statusDesc;
    private Integer orderType;

    private LocalDateTime payTime;
    private LocalDateTime shippingTime;
    private LocalDateTime completeTime;
    private LocalDateTime cancelTime;
    private LocalDateTime createTime;

    private String trackingNo;
    private String logisticsCompany;
    private String remark;

    private List<OrderItemVo> items;

    private Long timeoutRemaining;

    private Long refundId;

    private String refundNo;

    private Integer refundStatus;

    private String refundStatusDesc;

    private Boolean refundProcessing;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AddressVo {
        private String receiverName;
        private String receiverPhone;
        private String fullAddress;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OrderItemVo {
        private Long productId;
        private String productName;
        private String productImage;
        private BigDecimal productPrice;
        private Integer quantity;
        private BigDecimal subtotal;
    }
}
