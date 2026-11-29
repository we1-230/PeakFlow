package com.zhou.peakflow.task;

import com.zhou.peakflow.constant.OrderConstants;
import com.zhou.peakflow.service.RefundService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RefundSweepTask {
    private final RefundService refundService;
    private final TaskLock taskLock;

    private static final long REFUND_SWEEP_INTERVAL_MS = 10 * 60_000L;

    private static final long INITIAL_DELAY_MS = 90_000L;

    @Scheduled(initialDelay = INITIAL_DELAY_MS, fixedDelay = REFUND_SWEEP_INTERVAL_MS)
    public void sweepTimeoutRefunds() {
        taskLock.runExclusively("lock:task:refund-sweep:timeout", "退款兜底扫描-中间态收敛",
                () -> refundService.sweepTimeoutRefunds(OrderConstants.SWEEP_BATCH_SIZE));
    }
}
