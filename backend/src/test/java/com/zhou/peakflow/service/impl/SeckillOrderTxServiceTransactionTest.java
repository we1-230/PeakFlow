package com.zhou.peakflow.service.impl;

import com.zhou.peakflow.enums.ProductShelfStatus;
import com.zhou.peakflow.enums.SeckillFlag;
import com.zhou.peakflow.mapper.OrderItemMapper;
import com.zhou.peakflow.mapper.OrderMapper;
import com.zhou.peakflow.mapper.ProductMapper;
import com.zhou.peakflow.pojo.Address;
import com.zhou.peakflow.pojo.Order;
import com.zhou.peakflow.pojo.OrderItem;
import com.zhou.peakflow.pojo.Product;
import com.zhou.peakflow.service.AddressService;
import com.zhou.peakflow.utils.OrderNoGenerator;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 秒杀落库事务有效性单元测试。
 *
 * <p>这不是“跑一遍真实数据库回滚”，而是验证三件容易导致事务失效的事：</p>
 * <ol>
 *   <li>{@code createSeckillOrder} 上有 {@code @Transactional(rollbackFor = Exception.class)}；</li>
 *   <li>Bean 真的被 Spring AOP 代理了（同类内部 this 调用会绕过代理，事务就不生效）；</li>
 *   <li>方法抛异常时，事务拦截器真的调用了 rollback；正常返回时调用 commit。</li>
 * </ol>
 *
 * <p>真实数据库的回滚由集成测试/线上事务管理器保证；本单测用 Mock 事务管理器把
 * “拦截器有没有做正确决定”这件事单独钉住，跑得快、无外部依赖。</p>
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = SeckillOrderTxServiceTransactionTest.TxConfig.class)
@DisplayName("秒杀下单事务有效性单元测试（代理/回滚/提交）")
class SeckillOrderTxServiceTransactionTest {

    private static final Long USER_ID = 1001L;
    private static final Long PRODUCT_ID = 5L;
    private static final Long ADDRESS_ID = 2L;
    private static final Long ORDER_ID = 9001L;

    @TestConfiguration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class TxConfig {

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean
        ProductMapper productMapper() {
            return mock(ProductMapper.class);
        }

        @Bean
        OrderMapper orderMapper() {
            return mock(OrderMapper.class);
        }

        @Bean
        OrderItemMapper orderItemMapper() {
            return mock(OrderItemMapper.class);
        }

        @Bean
        AddressService addressService() {
            return mock(AddressService.class);
        }

        @Bean
        OrderNoGenerator orderNoGenerator() {
            return mock(OrderNoGenerator.class);
        }

        @Bean
        RocketMQTemplate rocketMQTemplate() {
            return mock(RocketMQTemplate.class);
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }

        /**
         * OrderNoGenerator 的 Mockito 代理类仍继承原类的 @Autowired redisTemplate 字段，
         * Spring 会尝试为它注入，这里补一个同类型 mock，避免上下文启动失败。
         */
        @Bean
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> redisTemplate() {
            return mock(RedisTemplate.class);
        }

        @Bean
        SeckillOrderTxService seckillOrderTxService(ProductMapper productMapper,
                                                    OrderMapper orderMapper,
                                                    OrderItemMapper orderItemMapper,
                                                    AddressService addressService,
                                                    OrderNoGenerator orderNoGenerator,
                                                    RocketMQTemplate rocketMQTemplate,
                                                    StringRedisTemplate stringRedisTemplate) {
            return new SeckillOrderTxService(productMapper, orderMapper, orderItemMapper,
                    addressService, orderNoGenerator, rocketMQTemplate, stringRedisTemplate);
        }
    }

    @Autowired
    private SeckillOrderTxService txService;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private ProductMapper productMapper;
    @Autowired
    private OrderMapper orderMapper;
    @Autowired
    private OrderItemMapper orderItemMapper;
    @Autowired
    private AddressService addressService;
    @Autowired
    private OrderNoGenerator orderNoGenerator;

    @BeforeEach
    void setUp() {
        // 这些 mock 是 Spring 单例 Bean，调用次数会跨用例累计；每个用例先重置
        org.mockito.Mockito.reset(transactionManager, productMapper, orderMapper, orderItemMapper,
                addressService, orderNoGenerator);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(productMapper.selectById(PRODUCT_ID)).thenReturn(product());
        when(addressService.getById(ADDRESS_ID)).thenReturn(address());
        when(productMapper.decreaseSeckillStockDirect(PRODUCT_ID)).thenReturn(1);
        when(orderNoGenerator.generate(anyString())).thenReturn("SKO-UNIT-TEST-0001");
        when(orderMapper.insert(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            order.setId(ORDER_ID);
            return 1;
        });
    }

    @Test
    @DisplayName("[事务配置] createSeckillOrder 必须是 public + @Transactional(rollbackFor=Exception)")
    void createSeckillOrder_shouldDeclareTransactionalRollbackForException() throws Exception {
        Method method = SeckillOrderTxService.class.getMethod(
                "createSeckillOrder", Long.class, Long.class, Long.class);
        Transactional transactional = method.getAnnotation(Transactional.class);

        assertNotNull(transactional, "缺少 @Transactional，异常不会回滚");
        assertTrue(Arrays.asList(transactional.rollbackFor()).contains(Exception.class),
                "rollbackFor 必须包含 Exception，否则受检异常不回滚");
        assertTrue(java.lang.reflect.Modifier.isPublic(method.getModifiers()),
                "方法必须是 public，否则 Spring 代理无法拦截");
    }

    @Test
    @DisplayName("[代理检查] Bean 必须被 AOP 代理，避免同类 this 调用导致事务失效")
    void seckillOrderTxService_shouldBeAopProxy() {
        assertTrue(AopUtils.isAopProxy(txService),
                "没有被代理：说明事务拦截器不会生效（常见于 new 对象或同类内部 this 调用）");
    }

    @Test
    @DisplayName("[异常回滚] 订单明细写入抛异常 → 事务拦截器调用 rollback，且不提交")
    void createSeckillOrder_whenItemInsertFails_shouldRollback() {
        when(orderItemMapper.insert(any(OrderItem.class)))
                .thenThrow(new IllegalStateException("模拟订单明细写入失败"));

        assertThrows(IllegalStateException.class,
                () -> txService.createSeckillOrder(USER_ID, PRODUCT_ID, ADDRESS_ID));

        verify(orderMapper).insert(any(Order.class));
        verify(orderItemMapper).insert(any(OrderItem.class));
        verify(transactionManager).rollback(any(TransactionStatus.class));
        verify(transactionManager, never()).commit(any());
    }

    @Test
    @DisplayName("[正常提交] 订单与明细都成功 → 事务拦截器调用 commit，不回滚")
    void createSeckillOrder_whenBothInsertsSucceed_shouldCommit() {
        when(orderItemMapper.insert(any(OrderItem.class))).thenReturn(1);

        Order order = txService.createSeckillOrder(USER_ID, PRODUCT_ID, ADDRESS_ID);

        assertNotNull(order);
        verify(transactionManager).commit(any(TransactionStatus.class));
        verify(transactionManager, never()).rollback(any());
    }

    private Product product() {
        Product product = new Product();
        product.setId(PRODUCT_ID);
        product.setName("事务测试商品");
        product.setImage("https://example.com/p.png");
        product.setIsSeckill(SeckillFlag.YES.getCode());
        product.setStatus(ProductShelfStatus.ON_SHELF.getCode());
        product.setSeckillStartTime(LocalDateTime.now().minusMinutes(1));
        product.setSeckillEndTime(LocalDateTime.now().plusMinutes(10));
        product.setSeckillPrice(new BigDecimal("99.00"));
        return product;
    }

    private Address address() {
        Address address = new Address();
        address.setId(ADDRESS_ID);
        address.setUserId(USER_ID);
        address.setReceiverName("测试用户");
        address.setReceiverPhone("13800000000");
        address.setProvince("浙江省");
        address.setCity("杭州市");
        address.setDistrict("西湖区");
        address.setDetailAddress("文三路 1 号");
        return address;
    }
}
