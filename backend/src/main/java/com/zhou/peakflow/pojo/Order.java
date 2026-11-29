package com.zhou.peakflow.pojo;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("`order`")
public class Order extends BaseEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String orderNo;

    private Long userId;

    private Long addressId;

    private String receiverName;

    private String receiverPhone;

    private String receiverProvince;

    private String receiverCity;

    private String receiverDistrict;

    private String receiverDetailAddress;

    private BigDecimal totalAmount;

    private BigDecimal payAmount;

    private Integer status;

    private LocalDateTime payTime;

    private LocalDateTime shippingTime;

    private LocalDateTime completeTime;

    private LocalDateTime cancelTime;

    private LocalDateTime refundTime;

    private BigDecimal refundAmount;

    private String trackingNo;

    private String logisticsCompany;

    private String remark;

    private Integer orderType;

    private Integer isSeckill;

    private Long seckillProductId;

    @Version
    private Integer version;
}
