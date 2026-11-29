package com.zhou.peakflow.mockpay;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class MockPayLedger {
    private static final String LOG_PREFIX = "【MockPay 台账】";
    private static final String PREFIX = "mockpay:";
    private static final String KEY_PAID = PREFIX + "paid:";
    private static final String KEY_REFUND = PREFIX + "refund:";
    private static final String KEY_REFUNDED = PREFIX + "refunded:";

    private static final Duration TTL = Duration.ofDays(30);

    private final StringRedisTemplate stringRedisTemplate;

    private final Map<String, String> degradedPaid = new ConcurrentHashMap<>();
    private final Map<String, String> degradedRefund = new ConcurrentHashMap<>();
    private final Set<String> degradedRefundedTrades = ConcurrentHashMap.newKeySet();

    public MockPayLedger(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public boolean markPaid(String outTradeNo, String tradeNo) {
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.opsForValue()
                    .setIfAbsent(KEY_PAID + outTradeNo, tradeNo, TTL));
        } catch (RedisConnectionFailureException e) {
            warnDegraded(e);
            return degradedPaid.putIfAbsent(outTradeNo, tradeNo) == null;
        }
    }

    public String getPaidTradeNo(String outTradeNo) {
        try {
            return stringRedisTemplate.opsForValue().get(KEY_PAID + outTradeNo);
        } catch (RedisConnectionFailureException e) {
            warnDegraded(e);
            return degradedPaid.get(outTradeNo);
        }
    }

    public boolean isPaid(String outTradeNo) {
        if (outTradeNo == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.hasKey(KEY_PAID + outTradeNo));
        } catch (RedisConnectionFailureException e) {
            warnDegraded(e);
            return degradedPaid.containsKey(outTradeNo);
        }
    }

    public String getRefundTradeNo(String outRefundNo) {
        try {
            return stringRedisTemplate.opsForValue().get(KEY_REFUND + outRefundNo);
        } catch (RedisConnectionFailureException e) {
            warnDegraded(e);
            return degradedRefund.get(outRefundNo);
        }
    }

    public boolean claimRefund(String outRefundNo, String refundTradeNo) {
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.opsForValue()
                    .setIfAbsent(KEY_REFUND + outRefundNo, refundTradeNo, TTL));
        } catch (RedisConnectionFailureException e) {
            warnDegraded(e);
            return degradedRefund.putIfAbsent(outRefundNo, refundTradeNo) == null;
        }
    }

    public void releaseRefund(String outRefundNo) {
        try {
            stringRedisTemplate.delete(KEY_REFUND + outRefundNo);
        } catch (RedisConnectionFailureException e) {
            warnDegraded(e);
            degradedRefund.remove(outRefundNo);
        }
    }

    public boolean claimTradeRefunded(String outTradeNo) {
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.opsForValue()
                    .setIfAbsent(KEY_REFUNDED + outTradeNo, "1", TTL));
        } catch (RedisConnectionFailureException e) {
            warnDegraded(e);
            return degradedRefundedTrades.add(outTradeNo);
        }
    }

    private void warnDegraded(Exception e) {
        log.warn("{}Redis 不可用，MockPay 台账降级为本实例内存（单机可用，但多实例一致性失效）", LOG_PREFIX, e);
    }
}
