package com.zhou.peakflow.enums;

import lombok.Getter;

@Getter
public enum OrderStatus {
    WAIT_PAY(0, "待付款"),

    PAID(1, "已付款"),

    SHIPPED(2, "已发货"),

    COMPLETED(3, "已完成"),

    CANCELLED(4, "已取消"),

    CLOSED(5, "已关闭"),

    REFUNDED(6, "已退款");

    private final Integer code;
    private final String desc;

    OrderStatus(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public static OrderStatus fromCode(Integer code) {
        for (OrderStatus status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        return null;
    }

    public static boolean canCancel(Integer code) {
        return WAIT_PAY.getCode().equals(code);
    }

    public static boolean canPay(Integer code) {
        return WAIT_PAY.getCode().equals(code);
    }

    public static boolean canRefund(Integer code) {
        return PAID.getCode().equals(code)
                || SHIPPED.getCode().equals(code)
                || COMPLETED.getCode().equals(code);
    }

    public static final String IN_FLIGHT_STATUS_SQL = "0,1,2";

    public static boolean isInFlight(Integer code) {
        return WAIT_PAY.getCode().equals(code)
                || PAID.getCode().equals(code)
                || SHIPPED.getCode().equals(code);
    }

    public static boolean isFinal(Integer code) {
        return CANCELLED.getCode().equals(code)
                || CLOSED.getCode().equals(code)
                || REFUNDED.getCode().equals(code)
                || COMPLETED.getCode().equals(code);
    }
}
