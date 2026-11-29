package com.zhou.peakflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.zhou.peakflow.dto.auth.LoginDto;
import com.zhou.peakflow.dto.auth.LoginResponseDto;
import com.zhou.peakflow.dto.auth.RegisterDto;
import com.zhou.peakflow.dto.auth.UserInfoDto;
import com.zhou.peakflow.dto.user.AdminUserPageDto;
import com.zhou.peakflow.dto.user.UpdateUserPasswordDto;
import com.zhou.peakflow.pojo.User;
import com.zhou.peakflow.vo.PageVo;
import org.springframework.web.multipart.MultipartFile;

public interface UserService extends IService<User> {
    LoginResponseDto register(RegisterDto registerDto);

    LoginResponseDto login(LoginDto loginDto, String ip);

    void logout(String token);

    LoginResponseDto refreshToken(String refreshToken);

    UserInfoDto getUserInfo(Long userId);

    boolean changePassword(String username, String oldPassword, String newPassword);

    String changAvatar(String token, MultipartFile file);

    boolean changeNickname(String token, String nickname);

    PageVo<User> listUsers(AdminUserPageDto adminUserPageDto);

    void banUser(Long userId);

    void unbanUser(Long userId);

    String resetPassword(Long userId);

    String forceChangePassword(UpdateUserPasswordDto updateUserPasswordDto);

    void recordLoginFail(String account);
}
