package com.zhou.peakflow.dto.product;

import com.zhou.peakflow.dto.page.PageRequest;
import lombok.Data;

@Data
public class SelectProductDto extends PageRequest {
    private Long categoryId;
    private String keyword;
}
