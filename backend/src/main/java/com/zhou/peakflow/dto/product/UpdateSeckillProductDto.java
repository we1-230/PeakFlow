package com.zhou.peakflow.dto.product;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import javax.validation.constraints.DecimalMin;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;

import static com.zhou.peakflow.constant.RegularPatterns.PRODUCT_NAME;
import static com.zhou.peakflow.constant.RegularPatterns.URL;

@Data
public class UpdateSeckillProductDto {
    @NotNull(message = "商品ID不能为空")
    @Min(value = 1, message = "商品ID必须大于0")
    private Long id;

    @NotBlank(message = "商品名称不能为空")
    @Pattern(regexp = PRODUCT_NAME, message = "商品名称只能包含中文、字母、数字、下划线、短横线，长度2-30位")
    private String name;

    @Size(max = 200, message = "商品描述长度不能超过200个字符")
    private String description;

    @Size(max = 2000, message = "商品详情长度不能超过2000个字符")
    private String detail;

    @NotBlank(message = "商品图片不能为空")
    @Pattern(regexp = URL, message = "商品图片必须是合法的http/https链接")
    private String image;

    @NotNull(message = "商品原价不能为空")
    @DecimalMin(value = "0.01", message = "商品原价必须大于0")
    private BigDecimal price;

    @NotNull(message = "秒杀价格不能为空")
    @DecimalMin(value = "0.01", message = "秒杀价格必须大于0")
    private BigDecimal seckillPrice;

    @Min(value = 0, message = "秒杀库存不能小于0")
    private Integer seckillStock;

    @NotNull(message = "商品分类ID不能为空")
    @Min(value = 1, message = "商品分类ID必须大于0")
    private Long categoryId;

    @NotNull(message = "秒杀开始时间不能为空")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private LocalDateTime seckillStartTime;

    @NotNull(message = "秒杀结束时间不能为空")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private LocalDateTime seckillEndTime;

    private Integer version;
}
