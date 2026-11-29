package com.zhou.peakflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhou.peakflow.enums.RefundStatus;
import com.zhou.peakflow.pojo.Order;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface OrderMapper extends BaseMapper<Order> {
    @Update("UPDATE `order` o " +
            "SET status = 3, complete_time = NOW(), version = version + 1, update_time = NOW() " +
            "WHERE o.id = #{orderId} " +
            "  AND o.status = 2 " +
            "  AND o.version = #{version} " +
            "  AND o.deleted = 0 " +
            "  AND NOT EXISTS (" +
            "      SELECT 1 FROM refund_record r " +
            "      WHERE r.order_id = o.id " +
            "        AND r.status IN (" + RefundStatus.OPEN_STATUS_SQL + ")" +
            "  )")
    int completeReceiptIfNoRefund(@Param("orderId") Long orderId,
                                  @Param("version") Integer version);

    @Update("UPDATE `order` " +
            "SET status = #{newStatus}, " +
            "    version = version + 1, " +
            "    update_time = NOW() " +
            "WHERE id = #{orderId} " +
            "  AND status = #{oldStatus} " +
            "  AND version = #{version} " +
            "  AND deleted = 0")
    int updateOrderStatus(@Param("orderId") Long orderId,
                          @Param("oldStatus") Integer oldStatus,
                          @Param("newStatus") Integer newStatus,
                          @Param("version") Integer version);

    @Update("UPDATE `order` o " +
            "SET status = #{newStatus}, shipping_time = NOW(), version = version + 1, update_time = NOW() " +
            "WHERE o.id = #{orderId} " +
            "  AND o.status = #{oldStatus} " +
            "  AND o.version = #{version} " +
            "  AND o.deleted = 0 " +
            "  AND NOT EXISTS (" +
            "      SELECT 1 FROM refund_record r " +
            "      WHERE r.order_id = o.id " +
            "        AND r.status IN (" + RefundStatus.OPEN_STATUS_SQL + ")" +
            "  )")
    int shipOrderIfNoRefund(@Param("orderId") Long orderId,
                            @Param("oldStatus") Integer oldStatus,
                            @Param("newStatus") Integer newStatus,
                            @Param("version") Integer version);

    @Update("UPDATE `order` SET status = 1, pay_time = NOW(), version = version + 1, update_time = NOW() " +
            "WHERE id = #{orderId} AND status = 0 AND version = #{version} AND deleted = 0")
    int paySuccess(@Param("orderId") Long orderId, @Param("version") Integer version);

    @Update("UPDATE `order` SET status = 4, cancel_time = NOW(), version = version + 1, update_time = NOW() " +
            "WHERE id = #{orderId} AND status = 0 AND version = #{version} AND deleted = 0")
    int cancelOrder(@Param("orderId") Long orderId, @Param("version") Integer version);

    @Update("UPDATE `order` SET status = 6, refund_time = NOW(), refund_amount = #{refundAmount}, " +
            "version = version + 1, update_time = NOW() " +
            "WHERE id = #{orderId} " +
            "AND status IN (1, 2, 3) " +
            "AND version = #{version} " +
            "AND deleted = 0")
    int refundOrder(@Param("orderId") Long orderId,
                    @Param("version") Integer version,
                    @Param("refundAmount") BigDecimal refundAmount);

    @Update("<script>" +
            "UPDATE `order` SET update_time = NOW() " +
            "<if test='trackingNo != null'>, tracking_no = #{trackingNo}</if>" +
            "<if test='logisticsCompany != null'>, logistics_company = #{logisticsCompany}</if>" +
            "<if test='remark != null'>, remark = #{remark}</if>" +
            " WHERE id = #{orderId} AND deleted = 0 " +
            "<if test='trackingNo != null'>" +
            "  AND (tracking_no = #{oldTrackingNo} " +
            "       OR (tracking_no IS NULL AND #{oldTrackingNo} IS NULL))" +
            "</if>" +
            "<if test='logisticsCompany != null'>" +
            "  AND (logistics_company = #{oldLogisticsCompany} " +
            "       OR (logistics_company IS NULL AND #{oldLogisticsCompany} IS NULL))" +
            "</if>" +
            "<if test='remark != null'>" +
            "  AND (remark = #{oldRemark} " +
            "       OR (remark IS NULL AND #{oldRemark} IS NULL))" +
            "</if>" +
            "</script>")
    int updateLogisticsInfoWithOldValue(
            @Param("orderId") Long orderId,
            @Param("trackingNo") String trackingNo,
            @Param("oldTrackingNo") String oldTrackingNo,
            @Param("logisticsCompany") String logisticsCompany,
            @Param("oldLogisticsCompany") String oldLogisticsCompany,
            @Param("remark") String remark,
            @Param("oldRemark") String oldRemark);

    @Select("SELECT COUNT(*) FROM `order` " +
            "WHERE user_id = #{userId} AND status = 0 AND deleted = 0")
    int countUnpaidByUserId(@Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM `order` " +
            "WHERE user_id = #{userId} AND status = 5 AND deleted = 0 " +
            "  AND cancel_time IS NOT NULL " +
            "  AND cancel_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)")
    int countRecentTimeoutClosedByUserId(@Param("userId") Long userId,
                                         @Param("days") Integer days);

    @Select("SELECT id FROM `order` " +
            "WHERE status = 0 AND deleted = 0 " +
            "  AND create_time <= #{deadline} " +
            "ORDER BY id LIMIT #{limit}")
    List<Long> selectTimeoutPendingOrderIds(@Param("deadline") LocalDateTime deadline,
                                            @Param("limit") int limit);

    @Select("SELECT id FROM `order` " +
            "WHERE status = 2 AND deleted = 0 " +
            "  AND shipping_time IS NOT NULL " +
            "  AND shipping_time <= #{deadline} " +
            "ORDER BY id LIMIT #{limit}")
    List<Long> selectAutoConfirmOrderIds(@Param("deadline") LocalDateTime deadline,
                                         @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM `order` WHERE deleted = 0")
    Long countAllOrders();

    @Select("SELECT COALESCE(SUM(pay_amount), 0) FROM `order` WHERE deleted = 0")
    BigDecimal sumGmv();

    @Select("SELECT COUNT(*) FROM `order` WHERE deleted = 0 AND create_time >= CURDATE()")
    Long countTodayOrders();

    @Select("SELECT COALESCE(SUM(pay_amount), 0) FROM `order` WHERE deleted = 0 AND create_time >= CURDATE()")
    BigDecimal sumTodayGmv();

    @Select("SELECT status, COUNT(*) AS cnt FROM `order` WHERE deleted = 0 GROUP BY status ORDER BY status")
    List<Map<String, Object>> selectOrderStatusDist();

    @Select("SELECT DATE(create_time) AS d, COUNT(*) AS cnt, COALESCE(SUM(pay_amount), 0) AS amt " +
            "FROM `order` WHERE deleted = 0 AND create_time >= DATE_SUB(CURDATE(), INTERVAL 7 DAY) " +
            "GROUP BY DATE(create_time) ORDER BY d")
    List<Map<String, Object>> selectTrend7();
}
