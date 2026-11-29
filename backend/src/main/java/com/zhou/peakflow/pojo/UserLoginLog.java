package com.zhou.peakflow.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("login_log")
public class UserLoginLog {
    private Long id;

    private Long userId;

    private String username;

    private String ip;

    private String loginTime;

    private String remark;
}
