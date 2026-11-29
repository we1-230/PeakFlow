package com.zhou.peakflow.dto.user;

import lombok.Data;

@Data
public class UpdateUserInfoDto {
    private String nickname;
    private String email;
    private String phone;
}
