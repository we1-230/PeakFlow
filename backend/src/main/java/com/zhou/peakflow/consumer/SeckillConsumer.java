package com.zhou.peakflow.consumer;

import com.alibaba.fastjson.JSON;
import com.zhou.peakflow.constant.SeckillConstants;
import com.zhou.peakflow.dto.order.SeckillMessageDto;
import com.zhou.peakflow.enums.ResultCode;
import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.pojo.Order;
import com.zhou.peakflow.service.impl.SeckillOrderTxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

import static com.zhou.peakflow.constant.CacheExpireConstants.SECKILL_IDEMPOTENT_HOURS;
import static com.zhou.peakflow.constant.CacheExpireConstants.SECKILL_PROCESS_HOURS;
import static com.zhou.peakflow.constant.OrderConstants.SECKILL_TOPIC;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_ORDER_SUCCESS;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_PROCESS;
import static com.zhou.peakflow.constant.SeckillConstants.SECKILL_CONSUMER_GROUP;

@Service
@RocketMQMessageListener(
        topic = SECKILL_TOPIC,
        consumerGroup = SECKILL_CONSUMER_GROUP,
        consumeThreadNumber = 64,
        consumeThreadMax = 64,
        maxReconsumeTimes = 3
)
@RequiredArgsConstructor
@Slf4j
public class SeckillConsumer implements RocketMQListener<String> {
    private final SeckillOrderTxService seckillOrderTxService;
    private final StringRedisTemplate stringRedisTemplate;

    private static final String LOG_PREFIX = "【秒杀消费者】";

    // 消费：消息幂等 -> 事务落库 -> 写结果/超时消息
    // 业务失败回滚 Redis 预扣，基础设施异常交给 MQ 重试
    @Override
    public void onMessage(String message) {
        SeckillMessageDto mqMsg;
        try {
            mqMsg = JSON.parseObject(message, SeckillMessageDto.class);
        } catch (Exception e) {
            log.error("{}消息解析失败，丢弃：{}", LOG_PREFIX, message, e);
            throw new RuntimeException("消息解析失败", e);
        }
        Long userId = mqMsg.getUserId();
        Long productId = mqMsg.getProductId();
        String requestId = mqMsg.getRequestId();

        if (!acquireProcessGate(requestId)) {
            log.warn("{}消息已处理过，跳过，requestId={}", LOG_PREFIX, requestId);
            return;
        }

        try {
            try {
                Order order = seckillOrderTxService.createSeckillOrder(userId, productId, mqMsg.getAddressId());

                writeSuccessResultQuietly(requestId, order.getId(), order.getOrderNo());
                sendTimeoutMessageQuietly(order.getId());
            } catch (BusinessException e) {
                seckillOrderTxService.writeFailResult(requestId, e.getMessage());
                seckillOrderTxService.rollbackRedisStock(productId, SeckillConstants.SECKILL_ORDER_QUANTITY);

                if (ResultCode.SECKILL_REPEAT.getCode().equals(e.getCode())) {
                    reacquirePurchaseGate(userId, productId);
                } else {
                    releasePurchaseGate(userId, productId);
                }

                log.warn("{}秒杀业务失败，requestId={}, userId={}, productId={}, code={}, reason={}",
                        LOG_PREFIX, requestId, userId, productId, e.getCode(), e.getMessage());
            }
        } catch (Exception e) {
            log.error("{}基础设施异常，交给MQ重试，requestId={}, userId={}, productId={}",
                    LOG_PREFIX, requestId, userId, productId, e);
            releasePurchaseGate(userId, productId);
            releaseProcessGate(requestId);
            throw new RuntimeException("秒杀消息处理失败，待重试", e);
        }
    }

    // 消费幂等门闩：同一 requestId 只处理一次
    private boolean acquireProcessGate(String requestId) {
        Boolean acquired = stringRedisTemplate.opsForValue()
                .setIfAbsent(SECKILL_PROCESS + ":" + requestId, "1",
                        SECKILL_PROCESS_HOURS, TimeUnit.HOURS);
        return Boolean.TRUE.equals(acquired);
    }

    private void releaseProcessGate(String requestId) {
        stringRedisTemplate.delete(SECKILL_PROCESS + ":" + requestId);
    }

    private void releasePurchaseGate(Long userId, Long productId) {
        stringRedisTemplate.delete(SECKILL_ORDER_SUCCESS + ":" + userId + ":" + productId);
    }

    private void reacquirePurchaseGate(Long userId, Long productId) {
        try {
            Boolean acquired = stringRedisTemplate.opsForValue()
                    .setIfAbsent(SECKILL_ORDER_SUCCESS + ":" + userId + ":" + productId, "1",
                            SECKILL_IDEMPOTENT_HOURS, TimeUnit.HOURS);
            log.info("{}【自愈】已补占购买权门闩，userId={}, productId={}, acquired={}",
                    LOG_PREFIX, userId, productId, acquired);
        } catch (Exception e) {
            log.error("{}【自愈】补占购买权门闩失败，userId={}, productId={}",
                    LOG_PREFIX, userId, productId, e);
        }
    }

    private void writeSuccessResultQuietly(String requestId, Long orderId, String orderNo) {
        try {
            seckillOrderTxService.writeSuccessResult(requestId, orderId, orderNo);
        } catch (Exception e) {
            log.error("{}成功结果写入失败，用户轮询将超时，但订单已落库，requestId={}, orderId={}",
                    LOG_PREFIX, requestId, orderId, e);
        }
    }

    private void sendTimeoutMessageQuietly(Long orderId) {
        try {
            seckillOrderTxService.sendSeckillTimeoutDelayMessage(orderId);
        } catch (Exception e) {
            log.error("{}超时消息发送失败，该订单无法自动关单，需人工关注，orderId={}", LOG_PREFIX, orderId, e);
        }
    }
}
