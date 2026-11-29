package com.zhou.peakflow.pojo;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("product")
public class Product extends BaseEntity{
    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private String description;

    private String detail;

    private String image;

    private BigDecimal price;

    private BigDecimal seckillPrice;

    private Integer stock;

    private Integer seckillStock;

    private Integer soldCount;

    private Long categoryId;

    private Integer isSeckill;

    private LocalDateTime seckillStartTime;

    private LocalDateTime seckillEndTime;

    private Integer status;

    private Integer version;

    @TableLogic
    private Integer deleted;
}
