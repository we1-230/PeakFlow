package com.zhou.peakflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhou.peakflow.enums.OrderStatus;
import com.zhou.peakflow.pojo.OrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OrderItemMapper extends BaseMapper<OrderItem> {
    int batchInsert(@Param("list") List<OrderItem> items);

    @Select("SELECT * FROM order_item WHERE order_id = #{orderId} and deleted = 0")
    List<OrderItem> selectByOrderId(@Param("orderId") Long orderId);

    List<OrderItem> selectByOrderIds(@Param("orderIds") List<Long> orderIds);

    @Select("SELECT COUNT(*) FROM order_item oi " +
            "JOIN `order` o ON o.id = oi.order_id " +
            "WHERE oi.product_id = #{productId} " +
            "  AND oi.deleted = 0 AND o.deleted = 0 " +
            "  AND o.status IN (" + OrderStatus.IN_FLIGHT_STATUS_SQL + ")")
    long countInFlightOrdersByProductId(@Param("productId") Long productId);

    @Select("SELECT COUNT(*) FROM order_item oi " +
            "JOIN `order` o ON o.id = oi.order_id " +
            "WHERE oi.product_id = #{productId} " +
            "  AND oi.deleted = 0 AND o.deleted = 0 " +
            "  AND o.status = #{status} " +
            "  AND (COALESCE(o.complete_time, o.create_time) IS NULL " +
            "       OR COALESCE(o.complete_time, o.create_time) >= #{windowStart})")
    long countInAfterSaleWindowOrdersByProductId(@Param("productId") Long productId,
                                                 @Param("status") Integer status,
                                                 @Param("windowStart") LocalDateTime windowStart);
}
