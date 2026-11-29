package com.zhou.peakflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhou.peakflow.pojo.PayRecord;
import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface PayRecordMapper extends BaseMapper<PayRecord> {
    @Select("SELECT * FROM pay_record WHERE out_trade_no = #{outTradeNo}")
    PayRecord selectByOutTradeNo(@Param("outTradeNo") String outTradeNo);

    @Select("SELECT * FROM pay_record WHERE order_id = #{orderId} AND status = 0 " +
            "ORDER BY id DESC LIMIT 1")
    PayRecord selectWaitPayByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT * FROM pay_record WHERE order_id = #{orderId} AND status = 1 " +
            "ORDER BY id DESC LIMIT 1")
    PayRecord selectPaidByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT * FROM pay_record WHERE order_id = #{orderId} AND status = 0 " +
            "ORDER BY id DESC LIMIT 1 FOR UPDATE")
    PayRecord selectWaitPayByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Update("UPDATE pay_record " +
            "SET status = 1, " +
            "    trade_no = #{tradeNo}, " +
            "    notify_time = #{notifyTime}, " +
            "    notify_content = #{notifyContent}, " +
            "    version = version + 1, " +
            "    update_time = NOW() " +
            "WHERE out_trade_no = #{outTradeNo} AND status = 0")
    int markPaid(@Param("outTradeNo") String outTradeNo,
                 @Param("tradeNo") String tradeNo,
                 @Param("notifyTime") LocalDateTime notifyTime,
                 @Param("notifyContent") String notifyContent);

    @Update("UPDATE pay_record SET status = 2, version = version + 1, update_time = NOW() " +
            "WHERE order_id = #{orderId} AND status = 0")
    int closeByOrderId(@Param("orderId") Long orderId);

    @Update("UPDATE pay_record SET status = 2, version = version + 1, update_time = NOW() " +
            "WHERE out_trade_no = #{outTradeNo} AND status = 0")
    int closeByOutTradeNo(@Param("outTradeNo") String outTradeNo);

    @Update("UPDATE pay_record SET status = 3, version = version + 1, update_time = NOW() " +
            "WHERE out_trade_no = #{outTradeNo} AND status = 1")
    int markRefunded(@Param("outTradeNo") String outTradeNo);

    @Select("SELECT p.id FROM pay_record p " +
            "JOIN `order` o ON o.id = p.order_id " +
            "WHERE p.status = 0 AND p.create_time <= #{deadline} " +
            "  AND o.status IN (0, 4, 5) AND o.deleted = 0 " +
            "ORDER BY p.id LIMIT #{limit}")
    List<Long> selectClosableExpiredPayIds(@Param("deadline") LocalDateTime deadline,
                                           @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM pay_record p " +
            "JOIN `order` o ON o.id = p.order_id " +
            "WHERE p.status = 0 AND p.create_time <= #{deadline} " +
            "  AND o.status IN (1, 2, 3, 6)")
    long countPaidOrderWithWaitPayRecord(@Param("deadline") LocalDateTime deadline);

    @Update("UPDATE pay_record SET status = 2, version = version + 1, update_time = NOW() " +
            "WHERE id = #{id} AND status = 0")
    int closeExpiredById(@Param("id") Long id);
}
