package com.zhou.peakflow.config.support;

import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.autoconfigure.RocketMQProperties;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.apache.rocketmq.spring.support.RocketMQMessageConverter;
import org.apache.rocketmq.spring.support.RocketMQMessageListenerContainerRegistrar;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Slf4j
public class ResilientRocketMQContainerRegistrar extends RocketMQMessageListenerContainerRegistrar
        implements ApplicationContextAware, ApplicationListener<ApplicationReadyEvent>, DisposableBean {
    private static final long RETRY_SECONDS = 10;

    private ApplicationContext applicationContext;

    private final ScheduledExecutorService retryExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "mq-consumer-retry");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<String, PendingConsumer> pending = new ConcurrentHashMap<>();

    private final Set<String> retrying = ConcurrentHashMap.newKeySet();

    public ResilientRocketMQContainerRegistrar(RocketMQMessageConverter messageConverter,
                                               ConfigurableEnvironment environment,
                                               RocketMQProperties properties) {
        super(messageConverter, environment, properties);
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) {
        super.setApplicationContext(applicationContext);
        this.applicationContext = applicationContext;
    }

    @Override
    public void registerContainer(String beanName, Object bean, RocketMQMessageListener annotation) {
        Set<String> before = beanDefinitionNames();
        try {
            super.registerContainer(beanName, bean, annotation);
            log.info("MQ 消费者启动成功：{}", beanName);
        } catch (Exception e) {
            removeFailedContainers(before);
            pending.put(beanName, new PendingConsumer(bean, annotation));
            log.error("MQ 不可用，消费者 {} 首次启动失败；已移除失败容器，应用继续启动，"
                            + "待应用就绪后每 {}s 后台重试：{}",
                    beanName, RETRY_SECONDS, e.getMessage());
        }
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (pending.isEmpty()) {
            return;
        }
        log.info("应用已就绪，开始对 {} 个未启动的 MQ 消费者做后台重试", pending.size());
        pending.forEach(this::scheduleRetry);
    }

    private void scheduleRetry(String beanName, PendingConsumer consumer) {
        if (!retrying.add(beanName)) {
            return;
        }
        retryExecutor.schedule(() -> retryOnce(beanName, consumer), RETRY_SECONDS, TimeUnit.SECONDS);
    }

    private void retryOnce(String beanName, PendingConsumer consumer) {
        Set<String> before = beanDefinitionNames();
        try {
            super.registerContainer(beanName, consumer.bean, consumer.annotation);
            pending.remove(beanName);
            retrying.remove(beanName);
            log.info("MQ 已恢复，消费者 {} 启动成功", beanName);
        } catch (Exception e) {
            removeFailedContainers(before);
            log.warn("MQ 仍未恢复，消费者 {} 将在 {}s 后继续重试：{}",
                    beanName, RETRY_SECONDS, e.getMessage());
            retryExecutor.schedule(() -> retryOnce(beanName, consumer), RETRY_SECONDS, TimeUnit.SECONDS);
        }
    }

    private Set<String> beanDefinitionNames() {
        ConfigurableListableBeanFactory beanFactory =
                ((ConfigurableApplicationContext) applicationContext).getBeanFactory();
        return new HashSet<>(Arrays.asList(beanFactory.getBeanDefinitionNames()));
    }

    private void removeFailedContainers(Set<String> before) {
        ConfigurableListableBeanFactory beanFactory =
                ((ConfigurableApplicationContext) applicationContext).getBeanFactory();
        for (String name : beanFactory.getBeanDefinitionNames()) {
            if (before.contains(name) || !name.startsWith(DefaultRocketMQListenerContainer.class.getName())) {
                continue;
            }
            try {
                if (beanFactory.containsSingleton(name)
                        && beanFactory instanceof org.springframework.beans.factory.support.DefaultListableBeanFactory) {
                    ((org.springframework.beans.factory.support.DefaultListableBeanFactory) beanFactory)
                            .destroySingleton(name);
                }
                if (beanFactory instanceof BeanDefinitionRegistry) {
                    ((BeanDefinitionRegistry) beanFactory).removeBeanDefinition(name);
                }
                log.info("已移除启动失败的消费者容器 Bean：{}", name);
            } catch (Exception e) {
                log.warn("移除失败容器 Bean 时异常：{}，msg={}", name, e.getMessage());
            }
        }
    }

    private static class PendingConsumer {
        private final Object bean;
        private final RocketMQMessageListener annotation;

        private PendingConsumer(Object bean, RocketMQMessageListener annotation) {
            this.bean = bean;
            this.annotation = annotation;
        }
    }

    @Override
    public void destroy() {
        retryExecutor.shutdownNow();
    }
}
