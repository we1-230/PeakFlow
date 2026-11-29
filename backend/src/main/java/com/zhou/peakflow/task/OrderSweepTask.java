package com.zhou.peakflow.task;

import com.zhou.peakflow.constant.OrderConstants;
import com.zhou.peakflow.service.OrderService;
import com.zhou.peakflow.service.PayService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OrderSweepTask {
    private final OrderService orderService;
    private final PayService payService;
    private final TaskLock taskLock;

    private static final long TIMEOUT_SWEEP_INTERVAL_MS = 60_000L;

    private static final long AUTO_CONFIRM_SWEEP_INTERVAL_MS = 30 * 60_000L;

    private static final long PAY_RECORD_SWEEP_INTERVAL_MS = 10 * 60_000L;

    private static final long INITIAL_DELAY_MS = 60_000L;

    @Scheduled(initialDelay = INITIAL_DELAY_MS, fixedDelay = TIMEOUT_SWEEP_INTERVAL_MS)
    public void sweepTimeoutPendingOrders() {
        taskLock.runExclusively("lock:task:order-sweep:timeout-pending", "订单兜底扫描-超时关单",
                () -> orderService.sweepTimeoutPendingOrders(OrderConstants.SWEEP_BATCH_SIZE));
    }

    @Scheduled(initialDelay = INITIAL_DELAY_MS, fixedDelay = AUTO_CONFIRM_SWEEP_INTERVAL_MS)
    public void sweepAutoConfirmReceipt() {
        taskLock.runExclusively("lock:task:order-sweep:auto-confirm", "订单兜底扫描-自动确认收货",
                () -> orderService.sweepAutoConfirmReceipt(OrderConstants.SWEEP_BATCH_SIZE));
    }

    @Scheduled(initialDelay = INITIAL_DELAY_MS, fixedDelay = PAY_RECORD_SWEEP_INTERVAL_MS)
    public void sweepExpiredPayRecords() {
        taskLock.runExclusively("lock:task:order-sweep:expired-pay", "订单兜底扫描-过期支付单",
                () -> payService.sweepExpiredPayRecords(OrderConstants.SWEEP_BATCH_SIZE));
    }
}
