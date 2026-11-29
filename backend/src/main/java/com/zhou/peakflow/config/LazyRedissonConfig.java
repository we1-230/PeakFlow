package com.zhou.peakflow.config;

import lombok.extern.slf4j.Slf4j;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.util.StringUtils;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;

@Slf4j
@Configuration
public class LazyRedissonConfig {
    @Bean(destroyMethod = "")
    public RedissonClient redissonClient(RedisProperties redisProperties) {
        return LazyRedissonInvocationHandler.createProxy(redisProperties);
    }

    static class LazyRedissonInvocationHandler implements InvocationHandler {
        private final RedisProperties properties;
        private volatile RedissonClient delegate;

        private LazyRedissonInvocationHandler(RedisProperties properties) {
            this.properties = properties;
        }

        static RedissonClient createProxy(RedisProperties properties) {
            LazyRedissonInvocationHandler handler = new LazyRedissonInvocationHandler(properties);
            return (RedissonClient) Proxy.newProxyInstance(
                    RedissonClient.class.getClassLoader(),
                    new Class[]{RedissonClient.class},
                    handler);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();

            if ("toString".equals(name) && (args == null || args.length == 0)) {
                return "LazyRedissonClient(initialized=" + (delegate != null) + ")";
            }
            if ("hashCode".equals(name) && (args == null || args.length == 0)) {
                return System.identityHashCode(proxy);
            }
            if ("equals".equals(name) && args != null && args.length == 1) {
                return proxy == args[0];
            }
            if ("isShutdown".equals(name) || "isShuttingDown".equals(name)) {
                return delegate == null || Boolean.TRUE.equals(method.invoke(delegate, args));
            }
            if ("shutdown".equals(name)) {
                if (delegate != null) {
                    delegate.shutdown();
                }
                return null;
            }

            RedissonClient client = getDelegate();
            try {
                return method.invoke(client, args);
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }
        }

        private RedissonClient getDelegate() {
            RedissonClient client = delegate;
            if (client == null) {
                synchronized (this) {
                    client = delegate;
                    if (client == null) {
                        try {
                            client = Redisson.create(buildConfig());
                            delegate = client;
                            log.info("Redisson 首次使用，连接 Redis 成功：{}:{}",
                                    properties.getHost(), properties.getPort());
                        } catch (Exception e) {
                            throw new RedisConnectionFailureException(
                                    "Redis 不可用，Redisson 初始化失败：" + properties.getHost()
                                            + ":" + properties.getPort(), e);
                        }
                    }
                }
            }
            return client;
        }

        private Config buildConfig() {
            Config config = new Config();
            SingleServerConfig single = config.useSingleServer()
                    .setAddress("redis://" + properties.getHost() + ":" + properties.getPort())
                    .setDatabase(properties.getDatabase())

                    .setConnectionMinimumIdleSize(0)
                    .setConnectionPoolSize(16)
                    .setRetryAttempts(1)
                    .setRetryInterval(500);
            if (StringUtils.hasText(properties.getPassword())) {
                single.setPassword(properties.getPassword());
            }
            Duration timeout = properties.getTimeout();
            if (timeout != null) {
                single.setTimeout((int) timeout.toMillis());
            }
            Duration connectTimeout = properties.getConnectTimeout();
            if (connectTimeout != null) {
                single.setConnectTimeout((int) connectTimeout.toMillis());
            }
            return config;
        }
    }
}
