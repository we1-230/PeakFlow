package com.zhou.peakflow.enums;

import lombok.Getter;

@Getter
public enum RefundStatus {
    APPLYING(0, "待审核"),

    REFUNDING(1, "退款中"),

    SUCCESS(2, "退款成功"),

    FAILED(3, "退款失败"),

    REJECTED(4, "已驳回"),

    CANCELLED(5, "用户已撤销"),

    CLOSED(6, "已作废"),

    WAIT_RETURN(7, "待用户退货");

    private final Integer code;
    private final String desc;

    RefundStatus(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public static RefundStatus fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (RefundStatus status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        return null;
    }

    public static boolean canAudit(Integer code) {
        return APPLYING.getCode().equals(code);
    }

    public static boolean canCancel(Integer code) {
        return APPLYING.getCode().equals(code) || WAIT_RETURN.getCode().equals(code);
    }

    public static boolean canConfirmReturn(Integer code) {
        return WAIT_RETURN.getCode().equals(code);
    }

    public static boolean canRetry(Integer code) {
        return FAILED.getCode().equals(code)
                || REFUNDING.getCode().equals(code);
    }

    public static boolean canClose(Integer code) {
        return FAILED.getCode().equals(code);
    }

    public static final String OPEN_STATUS_SQL = "0,1,3,7";

    public static final String CANCELLABLE_STATUS_SQL = "0,7";

    public static boolean isOpen(Integer code) {
        return APPLYING.getCode().equals(code)
                || REFUNDING.getCode().equals(code)
                || FAILED.getCode().equals(code)
                || WAIT_RETURN.getCode().equals(code);
    }

    public static boolean isProcessing(Integer code) {
        return APPLYING.getCode().equals(code)
                || WAIT_RETURN.getCode().equals(code)
                || REFUNDING.getCode().equals(code);
    }

    public static boolean isFinal(Integer code) {
        return SUCCESS.getCode().equals(code)
                || REJECTED.getCode().equals(code)
                || CANCELLED.getCode().equals(code)
                || CLOSED.getCode().equals(code);
    }
}
