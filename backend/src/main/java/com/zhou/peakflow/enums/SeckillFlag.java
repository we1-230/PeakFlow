package com.zhou.peakflow.enums;

import lombok.Getter;

@Getter
public enum SeckillFlag {
    NO(0, "否"),

    YES(1, "是");

    private final Integer code;
    private final String desc;

    SeckillFlag(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    public static SeckillFlag fromCode(Integer code) {
        for (SeckillFlag flag : values()) {
            if (flag.code.equals(code)) {
                return flag;
            }
        }
        return null;
    }
}
