package com.zhou.peakflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.zhou.peakflow.dto.user.AdminUserPageDto;
import com.zhou.peakflow.pojo.UserLoginLog;
import com.zhou.peakflow.vo.PageVo;

public interface UserLoginLogService extends IService<UserLoginLog> {
    PageVo<UserLoginLog> getUserLoginLog(String token, AdminUserPageDto adminUserPageDto);
}
