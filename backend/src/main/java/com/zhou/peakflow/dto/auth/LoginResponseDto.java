package com.zhou.peakflow.dto.auth;
import com.zhou.peakflow.constant.CommonConstant;
import com.zhou.peakflow.pojo.User;
import lombok.Builder;
import lombok.Data;

@Data
public class LoginResponseDto {
    private String token;

    private String tokenType;

    private UserInfo user;

    public LoginResponseDto(String token, User user) {
        this.token = token;
        this.tokenType = CommonConstant.TOKEN_PREFIX.trim();
        this.user = new UserInfo(user.getId(), user.getUsername(), user.getNickname(), user.getEmail(), user.getPhone(), user.getAvatar(), user.getStatus());
    }

    @Data
    @Builder
    public static class UserInfo {
        private Long id;
        private String username;
        private String nickname;
        private String email;
        private String phone;
        private String avatar;
        private Integer status;
    }
}
