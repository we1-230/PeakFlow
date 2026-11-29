package com.zhou.peakflow.pojo;
import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import javax.validation.constraints.NotBlank;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("user")
public class User extends BaseEntity {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    @JsonIgnore
    private String password;

    private String email;

    private String phone;

    @NotBlank(message = "昵称不能为空")
    private String nickname;

    private String avatar;

    private Integer status;

    private LocalDateTime lastLoginTime;

    private String lastLoginIp;

    private Integer isTempPassword;
}
