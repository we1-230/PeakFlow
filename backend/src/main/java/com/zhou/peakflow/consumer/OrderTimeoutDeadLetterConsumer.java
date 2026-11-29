package com.zhou.peakflow.consumer;

import com.zhou.peakflow.constant.OrderConstants;
import com.zhou.peakflow.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Slf4j
@Component
@RequiredArgsConstructor

@RocketMQMessageListener(
        topic = "%DLQ%" + OrderConstants.ORDER_TIMEOUT_CONSUMER_GROUP,
        consumerGroup = "order_timeout_dlq_group"
)
public class OrderTimeoutDeadLetterConsumer implements RocketMQListener<MessageExt> {
    private final OrderService orderService;

    private static final String LOG_PREFIX = "【订单超时死信队列】";

    @Override
    public void onMessage(MessageExt message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);

        log.error("{}【告警】订单超时消息重试耗尽进入死信，body={}, 已重试次数={}，"
                        + "将由兜底扫描接管，请排查 MQ 与数据库健康状态",
                LOG_PREFIX, body, message.getReconsumeTimes());

        try {
            orderService.sweepTimeoutPendingOrders(OrderConstants.SWEEP_BATCH_SIZE);
        } catch (Exception e) {
            log.error("{}死信触发兜底扫描失败，交由定时任务接管，body={}", LOG_PREFIX, body, e);
        }
    }
}
