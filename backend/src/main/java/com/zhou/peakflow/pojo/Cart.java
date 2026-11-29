package com.zhou.peakflow.pojo;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class Cart {
    private Long productId;

    private Integer quantity;

    private Integer selected;

    private String productName;

    private BigDecimal price;

    private String imageUrl;

    private Integer isSeckill;
}
