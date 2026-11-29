package com.zhou.peakflow.pojo;

import lombok.Data;

@Data
public class CaptchaVO {
    private String captchaUuid;

    private String imageBase64;
}
