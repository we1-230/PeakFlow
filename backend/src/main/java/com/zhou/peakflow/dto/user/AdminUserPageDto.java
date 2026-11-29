package com.zhou.peakflow.dto.user;

import com.zhou.peakflow.dto.page.PageRequest;
import lombok.Data;

@Data
public class AdminUserPageDto extends PageRequest {
    private String username;

    private Integer status;
}
