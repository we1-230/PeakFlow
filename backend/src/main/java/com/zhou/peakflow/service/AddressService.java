package com.zhou.peakflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.zhou.peakflow.dto.address.AddAddressDto;
import com.zhou.peakflow.dto.address.UpdateAddressDto;
import com.zhou.peakflow.pojo.Address;

import java.util.List;

public interface AddressService extends IService<Address> {
    List<Address> getUserAddresses(Long userId);

    Address getDefaultAddress(Long userId);

    void addAddress(AddAddressDto addAddressDto, Long userId);

    void updateAddress(UpdateAddressDto dto, Long userId);

    void deleteAddress(Long id, Long userId);

    void setDefaultAddress(Long id, Long userId);
}
