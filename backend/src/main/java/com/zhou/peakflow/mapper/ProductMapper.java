package com.zhou.peakflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhou.peakflow.pojo.Product;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ProductMapper extends BaseMapper<Product> {
    @Update("UPDATE product " +
            "SET stock = stock - #{quantity}, version = version + 1 " +
            "WHERE id = #{productId} " +
            "AND version = #{version} " +
            "AND stock >= #{quantity} " +
            "AND status = 1 " +
            "AND is_seckill = 0 " +
            "AND deleted = 0")
    int deductStockWithVersion(@Param("productId") Long productId,
                               @Param("quantity") Integer quantity,
                               @Param("version") Integer version);

    @Update("UPDATE product SET name=#{name}, detail=#{detail}, price=#{price}, " +
            "seckill_price=#{seckillPrice}, stock=#{stock}, seckill_stock=#{seckillStock}, " +
            "seckill_start_time=#{seckillStartTime}, seckill_end_time=#{seckillEndTime}, " +
            "description=#{description}, image=#{image}, category_id=#{categoryId}, " +
            "status=#{status}, version=version+1, update_time=NOW() " +
            "WHERE id=#{id} AND version=#{version}")
    int updateProductWithOptimisticLock(Product product);

    @Update("UPDATE product " +
            "SET status = #{newStatus}, version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} " +
            "AND status = #{oldStatus} " +
            "AND version = #{version} " +
            "AND is_seckill = 0 " +
            "AND deleted = 0")
    int updateStatusWithVersion(@Param("id") Long id,
                                @Param("oldStatus") Integer oldStatus,
                                @Param("newStatus") Integer newStatus,
                                @Param("version") Integer version);

    @Update("UPDATE product " +
            "SET deleted = 1, version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} " +
            "AND version = #{version} " +
            "AND status = 0 " +
            "AND is_seckill = 0 " +
            "AND deleted = 0")
    int deleteProductWithVersion(@Param("id") Long id, @Param("version") Integer version);

    @Update("UPDATE product SET stock = stock + #{quantity} WHERE id = #{productId}")
    int rollbackStock(@Param("productId") Long productId,
                      @Param("quantity") Integer quantity);

    @Update("UPDATE product SET seckill_stock = seckill_stock - 1, " +
            "sold_count = sold_count + 1 " +
            "WHERE id = #{productId} AND seckill_stock > 0 AND deleted = 0")
    int decreaseSeckillStockDirect(@Param("productId") Long productId);

    @Update("UPDATE product SET seckill_stock = seckill_stock + 1, " +
            "sold_count = sold_count - 1 " +
            "WHERE id = #{productId} AND deleted = 0")
    int rollbackSeckillStockDb(@Param("productId") Long productId);

    @Update("UPDATE product SET seckill_stock = seckill_stock + #{quantity}, " +
            "sold_count = GREATEST(sold_count - #{quantity}, 0) " +
            "WHERE id = #{productId} AND deleted = 0")
    int rollbackSeckillStockByQuantity(@Param("productId") Long productId,
                                       @Param("quantity") Integer quantity);

    @Select("SELECT COUNT(*) FROM product WHERE deleted = 0")
    Long countAllProducts();

    @Select("SELECT COUNT(*) FROM product WHERE is_seckill = 1 AND deleted = 0")
    Long countSeckillProducts();
}
