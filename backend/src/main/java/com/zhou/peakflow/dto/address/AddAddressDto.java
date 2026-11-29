package com.zhou.peakflow.dto.address;

import javax.validation.constraints.*;
import lombok.Data;

import static com.zhou.peakflow.constant.RegularPatterns.PHONE;

@Data
public class AddAddressDto {
    @NotBlank(message = "收货人姓名不能为空")
    private String receiverName;

    @NotBlank(message = "收货人电话不能为空")
    @Pattern(regexp = PHONE, message = "手机号格式不正确")
    private String receiverPhone;

    @NotBlank(message = "省份不能为空")
    private String province;

    @NotBlank(message = "城市不能为空")
    private String city;

    @NotBlank(message = "区/县不能为空")
    private String district;

    @NotBlank(message = "详细地址不能为空")
    private String detailAddress;
}
