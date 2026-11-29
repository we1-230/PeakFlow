package com.zhou.peakflow.enums;

import lombok.Getter;

@Getter
public enum UserAccountStatus {
    DISABLED(0, "禁用"),

    ENABLED(1, "启用");

    private final Integer code;
    private final String desc;

    UserAccountStatus(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public static UserAccountStatus fromCode(Integer code) {
        for (UserAccountStatus status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        return null;
    }
}
