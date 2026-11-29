package com.zhou.peakflow.enums;

import lombok.Getter;

@Getter
public enum ProductShelfStatus {
    OFF_SHELF(0, "下架"),

    ON_SHELF(1, "上架");

    private final Integer code;
    private final String desc;

    ProductShelfStatus(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public static ProductShelfStatus fromCode(Integer code) {
        for (ProductShelfStatus status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        return null;
    }

    public static boolean isValid(Integer code) {
        return fromCode(code) != null;
    }
}
