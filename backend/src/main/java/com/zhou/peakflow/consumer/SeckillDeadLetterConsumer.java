package com.zhou.peakflow.consumer;

import com.alibaba.fastjson.JSON;
import com.zhou.peakflow.constant.SeckillConstants;
import com.zhou.peakflow.dto.order.SeckillMessageDto;
import com.zhou.peakflow.service.impl.SeckillOrderTxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_ORDER_SUCCESS;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_PROCESS;
import static com.zhou.peakflow.constant.SeckillConstants.SECKILL_CONSUMER_GROUP;

@Component
@RequiredArgsConstructor
@Slf4j

@RocketMQMessageListener(
        topic = "%DLQ%" + SECKILL_CONSUMER_GROUP,
        consumerGroup = "seckill_order_dlq_group"
)
public class SeckillDeadLetterConsumer implements RocketMQListener<MessageExt> {
    private final SeckillOrderTxService seckillOrderTxService;
    private final StringRedisTemplate stringRedisTemplate;

    private static final String LOG_PREFIX = "【秒杀死信队列】";

    @Override
    public void onMessage(MessageExt message) {
        log.error("{}消息重试耗尽，执行最终兜底，msgId={}", LOG_PREFIX, message.getMsgId());
        log.error("{}消息内容={}", LOG_PREFIX, new String(message.getBody(), StandardCharsets.UTF_8));

        try {
            SeckillMessageDto mqMsg = JSON.parseObject(message.getBody(), SeckillMessageDto.class);
            Long userId = mqMsg.getUserId();
            Long productId = mqMsg.getProductId();
            String requestId = mqMsg.getRequestId();
            releasePurchaseGate(userId, productId);

            seckillOrderTxService.writeFailResult(requestId, "系统繁忙，请稍后重试");

            stringRedisTemplate.delete(SECKILL_ORDER_SUCCESS + ":" + userId + ":" + productId);

            seckillOrderTxService.rollbackRedisStock(productId, SeckillConstants.SECKILL_ORDER_QUANTITY);

            log.error("{}兜底处理完成，userId={}, productId={}, requestId={}",
                    LOG_PREFIX, userId, productId, requestId);
        } catch (Exception e) {
            log.error("{}兜底处理异常，需人工介入", LOG_PREFIX, e);
        }
    }

    private void releasePurchaseGate(Long userId, Long productId) {
        stringRedisTemplate.delete(SECKILL_ORDER_SUCCESS + ":" + userId + ":" + productId);
    }
}
