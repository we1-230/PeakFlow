package com.zhou.peakflow.enums;

import lombok.Getter;

@Getter
public enum PayStatus {
    WAIT_PAY(0, "待支付"),

    SUCCESS(1, "支付成功"),

    CLOSED(2, "已关闭"),

    REFUNDED(3, "已退款");

    private final Integer code;
    private final String desc;

    PayStatus(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public static PayStatus fromCode(Integer code) {
        for (PayStatus status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        return null;
    }

    public static boolean canPay(Integer code) {
        return WAIT_PAY.getCode().equals(code);
    }
}
