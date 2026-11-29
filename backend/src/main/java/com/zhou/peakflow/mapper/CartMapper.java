package com.zhou.peakflow.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface CartMapper {
    @Update("UPDATE cart SET deleted = 1 WHERE product_id = #{productId} AND deleted = 0")
    void deleteByProductId(@Param("productId") Long productId);
}
