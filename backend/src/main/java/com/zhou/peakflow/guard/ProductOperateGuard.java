package com.zhou.peakflow.guard;

import com.zhou.peakflow.config.RefundProperties;
import com.zhou.peakflow.enums.OrderStatus;
import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.mapper.OrderItemMapper;
import com.zhou.peakflow.mapper.RefundRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class ProductOperateGuard {
    private final OrderItemMapper orderItemMapper;
    private final RefundRecordMapper refundRecordMapper;
    private final RefundProperties refundProperties;

    private static final String LOG_PREFIX = "【商品占用校验】";

    private static final int DEFAULT_WINDOW_DAYS = 15;

    public void assertReleasable(Long productId, String action) {
        if (productId == null || productId <= 0) {
            throw new BusinessException("商品ID不合法");
        }

        long inFlightCount = orderItemMapper.countInFlightOrdersByProductId(productId);
        if (inFlightCount > 0) {
            log.warn("{}存在在途订单，拒绝{}，productId={}, 在途订单数={}",
                    LOG_PREFIX, action, productId, inFlightCount);
            throw new BusinessException("该商品存在 " + inFlightCount
                    + " 笔未完成订单（待付款/已付款/已发货），暂不可" + action
                    + "，请等订单完结或退款完成后再操作");
        }

        long openRefundCount = refundRecordMapper.countOpenRefundsByProductId(productId);
        if (openRefundCount > 0) {
            log.warn("{}存在未完结的退款/售后单，拒绝{}，productId={}, 未完结数={}",
                    LOG_PREFIX, action, productId, openRefundCount);
            throw new BusinessException("该商品存在 " + openRefundCount
                    + " 笔进行中的退款/售后单（待审核/退款中/待退货），暂不可" + action
                    + "，请先处理完售后流程");
        }

        int windowDays = resolveWindowDays();
        long inWindowCount = countOrdersInAfterSaleWindow(productId, windowDays);
        if (inWindowCount > 0) {
            log.warn("{}存在仍在售后保障期内的已完成订单，拒绝{}，productId={}, 笔数={}, 窗口={}天",
                    LOG_PREFIX, action, productId, inWindowCount, windowDays);
            throw new BusinessException("该商品有 " + inWindowCount
                    + " 笔订单仍在售后保障期内（确认收货后 " + windowDays + " 天内），暂不可" + action
                    + "，请等保障期结束或售后处理完毕后再操作");
        }

        log.info("{}校验通过，可{}，productId={}", LOG_PREFIX, action, productId);
    }

    private long countOrdersInAfterSaleWindow(Long productId, int windowDays) {
        LocalDateTime windowStart = LocalDateTime.now().minusDays(windowDays);
        return orderItemMapper.countInAfterSaleWindowOrdersByProductId(
                productId, OrderStatus.COMPLETED.getCode(), windowStart);
    }

    private int resolveWindowDays() {
        Integer days = refundProperties.getWindowDays();
        return days == null ? DEFAULT_WINDOW_DAYS : days;
    }
}
