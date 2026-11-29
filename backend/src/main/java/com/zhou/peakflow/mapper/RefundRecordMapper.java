package com.zhou.peakflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhou.peakflow.enums.RefundStatus;
import com.zhou.peakflow.pojo.RefundRecord;
import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface RefundRecordMapper extends BaseMapper<RefundRecord> {
    @Select("SELECT * FROM refund_record WHERE refund_no = #{refundNo}")
    RefundRecord selectByRefundNo(@Param("refundNo") String refundNo);

    @Select("SELECT * FROM refund_record WHERE order_id = #{orderId} AND status IN ("
            + RefundStatus.OPEN_STATUS_SQL + ") ORDER BY id DESC LIMIT 1")
    RefundRecord selectOpenByOrderId(@Param("orderId") Long orderId);

    @Select("<script>" +
            "SELECT * FROM refund_record WHERE status IN (" + RefundStatus.OPEN_STATUS_SQL + ") AND order_id IN " +
            "<foreach collection='orderIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    List<RefundRecord> selectOpenByOrderIds(@Param("orderIds") List<Long> orderIds);

    @Select("SELECT * FROM refund_record WHERE order_id = #{orderId} ORDER BY id DESC LIMIT 1")
    RefundRecord selectLatestByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT COUNT(*) FROM order_item oi " +
            "JOIN refund_record rr ON rr.order_id = oi.order_id " +
            "WHERE oi.product_id = #{productId} AND oi.deleted = 0 " +
            "  AND rr.status IN (" + RefundStatus.OPEN_STATUS_SQL + ")")
    long countOpenRefundsByProductId(@Param("productId") Long productId);

    @Select("<script>" +
            "SELECT * FROM refund_record WHERE order_id IN " +
            "<foreach collection='orderIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            " ORDER BY order_id, id DESC" +
            "</script>")
    List<RefundRecord> selectLatestByOrderIds(@Param("orderIds") List<Long> orderIds);

    @Select("SELECT id FROM refund_record " +
            "WHERE status = 0 AND apply_time IS NOT NULL AND apply_time <= #{deadline} " +
            "ORDER BY id LIMIT #{limit}")
    List<Long> selectTimeoutApplyingIds(@Param("deadline") LocalDateTime deadline,
                                        @Param("limit") int limit);

    @Select("SELECT id FROM refund_record " +
            "WHERE status = 1 AND update_time IS NOT NULL AND update_time <= #{deadline} " +
            "ORDER BY id LIMIT #{limit}")
    List<Long> selectStuckRefundingIds(@Param("deadline") LocalDateTime deadline,
                                       @Param("limit") int limit);

    @Select("SELECT id FROM refund_record " +
            "WHERE status = 7 AND return_received_time IS NULL " +
            "  AND update_time IS NOT NULL AND update_time <= #{deadline} " +
            "ORDER BY id LIMIT #{limit}")
    List<Long> selectTimeoutWaitReturnIds(@Param("deadline") LocalDateTime deadline,
                                          @Param("limit") int limit);

    @Update("UPDATE refund_record " +
            "SET status = #{newStatus}, auditor_id = #{auditorId}, auditor_name = #{auditorName}, " +
            "    audit_time = NOW(), audit_remark = #{auditRemark}, " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} AND status = 0")
    int approve(@Param("id") Long id,
                @Param("auditorId") Long auditorId,
                @Param("auditorName") String auditorName,
                @Param("auditRemark") String auditRemark,
                @Param("newStatus") Integer newStatus);

    @Update("UPDATE refund_record " +
            "SET status = 4, auditor_id = #{auditorId}, auditor_name = #{auditorName}, " +
            "    audit_time = NOW(), audit_remark = #{auditRemark}, " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} AND status = 0")
    int reject(@Param("id") Long id,
               @Param("auditorId") Long auditorId,
               @Param("auditorName") String auditorName,
               @Param("auditRemark") String auditRemark);

    @Update("UPDATE refund_record " +
            "SET status = 5, audit_remark = #{auditRemark}, " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} AND status IN (" + RefundStatus.CANCELLABLE_STATUS_SQL + ")")
    int cancel(@Param("id") Long id, @Param("auditRemark") String auditRemark);

    @Update("UPDATE refund_record " +
            "SET status = 2, refund_trade_no = #{refundTradeNo}, refund_time = NOW(), " +
            "    fail_reason = NULL, notify_content = #{notifyContent}, " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE refund_no = #{refundNo} AND status IN (1, 3)")
    int markRefundSuccess(@Param("refundNo") String refundNo,
                          @Param("refundTradeNo") String refundTradeNo,
                          @Param("notifyContent") String notifyContent);

    @Update("UPDATE refund_record " +
            "SET status = 3, fail_reason = #{failReason}, " +
            "    notify_content = #{notifyContent}, " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE refund_no = #{refundNo} AND status = 1")
    int markRefundFailed(@Param("refundNo") String refundNo,
                         @Param("failReason") String failReason,
                         @Param("notifyContent") String notifyContent);

    @Update("UPDATE refund_record " +
            "SET status = 1, fail_reason = NULL, " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} AND status IN (1, 3)")
    int markRefunding(@Param("id") Long id);

    @Update("UPDATE refund_record " +
            "SET status = 6, audit_remark = #{remark}, " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} AND status = 7 AND return_received_time IS NULL")
    int closeAbandonedWaitReturn(@Param("id") Long id, @Param("remark") String remark);

    @Update("UPDATE refund_record " +
            "SET status = 6, auditor_id = #{operatorId}, auditor_name = #{operatorName}, " +
            "    audit_time = NOW(), audit_remark = #{remark}, " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} AND status = 3")
    int closeFailed(@Param("id") Long id,
                    @Param("operatorId") Long operatorId,
                    @Param("operatorName") String operatorName,
                    @Param("remark") String remark);

    @Update("UPDATE refund_record " +
            "SET status = 1, return_received_time = NOW(), " +
            "    version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} " +
            "  AND status = 7 " +
            "  AND refund_type = 2 " +
            "  AND return_received_time IS NULL")
    int confirmReturnReceived(@Param("id") Long id);

    @Insert("INSERT INTO refund_record " +
            "(refund_no, order_id, order_no, user_id, out_trade_no, refund_amount, refund_type, " +
            " refund_channel, reason, return_logistics_company, return_tracking_no, " +
            " status, apply_time, version, create_time, update_time) " +
            "SELECT " +
            "  #{refundNo}, o.id, o.order_no, o.user_id, #{outTradeNo}, #{refundAmount}, #{refundType}, " +
            "  #{refundChannel}, #{reason}, #{returnLogisticsCompany}, #{returnTrackingNo}, " +
            "  #{status}, NOW(), 0, NOW(), NOW() " +
            "FROM `order` o " +
            "WHERE o.id = #{orderId} " +
            "  AND o.user_id = #{userId} " +
            "  AND o.status IN (1, 2, 3) " +
            "  AND o.version = #{version} " +
            "  AND o.deleted = 0")
    int insertRefundIfOrderRefundable(
            @Param("refundNo") String refundNo,
            @Param("orderId") Long orderId,
            @Param("userId") Long userId,
            @Param("outTradeNo") String outTradeNo,
            @Param("refundAmount") java.math.BigDecimal refundAmount,
            @Param("refundChannel") String refundChannel,
            @Param("reason") String reason,
            @Param("status") Integer status,
            @Param("version") Integer version,
            @Param("refundType") Integer refundType,
            @Param("returnLogisticsCompany") String returnLogisticsCompany,
            @Param("returnTrackingNo") String returnTrackingNo);
}
