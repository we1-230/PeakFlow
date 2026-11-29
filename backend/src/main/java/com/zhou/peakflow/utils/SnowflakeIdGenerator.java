package com.zhou.peakflow.utils;

import com.zhou.peakflow.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;

@Slf4j
@Component
public class SnowflakeIdGenerator {
    private static final long EPOCH = 1577836800000L;
    private static final long WORKER_ID_BITS = 5L;
    private static final long DATACENTER_ID_BITS = 5L;
    private static final long SEQUENCE_BITS = 12L;

    private static final long MAX_WORKER_ID = (1L << WORKER_ID_BITS) - 1;
    private static final long MAX_DATACENTER_ID = (1L << DATACENTER_ID_BITS) - 1;
    private static final long MAX_SEQUENCE = (1L << SEQUENCE_BITS) - 1;

    private static final long WORKER_ID_SHIFT = SEQUENCE_BITS;
    private static final long DATACENTER_ID_SHIFT = SEQUENCE_BITS + WORKER_ID_BITS;
    private static final long TIMESTAMP_SHIFT = SEQUENCE_BITS + WORKER_ID_BITS + DATACENTER_ID_BITS;

    private static final long MAX_BACKWARD_MS = 5;

    private long lastTimestamp = -1L;

    private long sequence = 0L;

    @Value("${snowflake.worker-id:1}")
    private long workerId;

    @Value("${snowflake.datacenter-id:1}")
    private long dataCenterId;

    @PostConstruct
    void validateConfig() {
        if (workerId < 0 || workerId > MAX_WORKER_ID) {
            throw new BusinessException("snowflake.worker-id 必须在 0~" + MAX_WORKER_ID + " 之间，当前=" + workerId);
        }
        if (dataCenterId < 0 || dataCenterId > MAX_DATACENTER_ID) {
            throw new BusinessException("snowflake.datacenter-id 必须在 0~" + MAX_DATACENTER_ID + " 之间，当前=" + dataCenterId);
        }
        log.info("雪花 ID 生成器就绪：workerId={} datacenterId={}（多实例部署时各实例的 workerId 必须互不相同）",
                workerId, dataCenterId);
    }

    public synchronized long nextId() {
        long timestamp = timeGen();

        if (timestamp < lastTimestamp) {
            long offset = lastTimestamp - timestamp;
            if (offset <= MAX_BACKWARD_MS) {
                log.warn("检测到时钟回拨 {}ms，正在等待时间追赶...", offset);
                try {
                    wait(offset << 1);
                    timestamp = timeGen();
                    if (timestamp < lastTimestamp) {
                        log.error("等待后时钟仍回拨，触发备用ID生成方案");
                        return nextIdWithFallback();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.error("等待被中断", e);
                    return nextIdWithFallback();
                }
            } else {
                log.error("时钟回拨过大: {}ms，无法生成合法ID", offset);
                throw new BusinessException("时钟回拨过大，无法生成ID");
            }
        }

        if (timestamp == lastTimestamp) {
            sequence = (sequence + 1) & MAX_SEQUENCE;
            if (sequence == 0) {
                timestamp = tilNextMillis(lastTimestamp);
            }
        } else {
            sequence = 0L;
        }

        lastTimestamp = timestamp;

        return ((timestamp - EPOCH) << TIMESTAMP_SHIFT)
                | (dataCenterId << DATACENTER_ID_SHIFT)
                | (workerId << WORKER_ID_SHIFT)
                | sequence;
    }

    private long nextIdWithFallback() {
        log.warn("使用备用ID生成方案");
        return System.currentTimeMillis() * 10000L + (long) (Math.random() * 10000);
    }

    private long timeGen() {
        return System.currentTimeMillis();
    }

    private long tilNextMillis(long lastTimestamp) {
        long timestamp = timeGen();
        while (timestamp <= lastTimestamp) {
            timestamp = timeGen();
        }
        return timestamp;
    }
}
