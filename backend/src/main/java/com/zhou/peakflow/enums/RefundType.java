package com.zhou.peakflow.enums;

import lombok.Getter;

@Getter
public enum RefundType {
    REFUND_ONLY(1, "仅退款"),

    RETURN_AND_REFUND(2, "退货退款");

    private final Integer code;
    private final String desc;

    RefundType(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public static RefundType fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (RefundType type : values()) {
            if (type.code.equals(code)) {
                return type;
            }
        }
        return null;
    }

    public static Integer resolveByOrderStatus(Integer orderStatus) {
        if (OrderStatus.SHIPPED.getCode().equals(orderStatus)
                || OrderStatus.COMPLETED.getCode().equals(orderStatus)) {
            return RETURN_AND_REFUND.getCode();
        }
        return REFUND_ONLY.getCode();
    }

    public static boolean isReturnAndRefund(Integer code) {
        return RETURN_AND_REFUND.getCode().equals(code);
    }
}
