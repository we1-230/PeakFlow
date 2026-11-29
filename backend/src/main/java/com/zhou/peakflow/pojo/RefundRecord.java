package com.zhou.peakflow.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("refund_record")
public class RefundRecord extends BaseEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String refundNo;

    private Long orderId;

    private String orderNo;

    private Long userId;

    private String outTradeNo;

    private String refundTradeNo;

    private BigDecimal refundAmount;

    private Integer refundType;

    private String refundChannel;

    private String reason;

    private String returnLogisticsCompany;

    private String returnTrackingNo;

    private LocalDateTime returnReceivedTime;

    private Integer status;

    private Long auditorId;

    private String auditorName;

    private LocalDateTime auditTime;

    private String auditRemark;

    private String failReason;

    private LocalDateTime applyTime;

    private LocalDateTime refundTime;

    private String notifyContent;

    @Version
    private Integer version;
}
