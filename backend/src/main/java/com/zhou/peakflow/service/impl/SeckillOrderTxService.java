package com.zhou.peakflow.service.impl;

import com.alibaba.fastjson.JSON;
import com.zhou.peakflow.constant.OrderConstants;
import com.zhou.peakflow.enums.OrderStatus;
import com.zhou.peakflow.enums.ProductShelfStatus;
import com.zhou.peakflow.constant.SeckillConstants;
import com.zhou.peakflow.enums.SeckillFlag;
import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.enums.ResultCode;
import com.zhou.peakflow.mapper.OrderItemMapper;
import com.zhou.peakflow.mapper.OrderMapper;
import com.zhou.peakflow.mapper.ProductMapper;
import com.zhou.peakflow.pojo.Address;
import com.zhou.peakflow.pojo.Order;
import com.zhou.peakflow.pojo.OrderItem;
import com.zhou.peakflow.pojo.Product;
import com.zhou.peakflow.service.AddressService;
import com.zhou.peakflow.utils.OrderNoGenerator;
import com.zhou.peakflow.vo.SeckillResultVo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static com.zhou.peakflow.constant.CacheExpireConstants.SECKILL_RESULT_MINUTES;
import static com.zhou.peakflow.constant.OrderConstants.ORDER_TYPE_SECKILL;
import static com.zhou.peakflow.constant.OrderConstants.SECKILL_ORDER_NO_PREFIX;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_RESULT;
import static com.zhou.peakflow.constant.RedisKeyConstant.SECKILL_STOCK;

@Slf4j
@Service
@RequiredArgsConstructor
public class SeckillOrderTxService {
    private final ProductMapper productMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final AddressService addressService;
    private final OrderNoGenerator orderNoGenerator;
    private final RocketMQTemplate rocketMQTemplate;
    private final StringRedisTemplate stringRedisTemplate;

    private static final String LOG_PREFIX = "【秒杀事务】";

    private DefaultRedisScript<Long> stockRestoreScript;

    @PostConstruct
    public void initLua() {
        stockRestoreScript = new DefaultRedisScript<>();
        stockRestoreScript.setResultType(Long.class);
        stockRestoreScript.setScriptSource(new ResourceScriptSource(
                new ClassPathResource("lua/seckill_stock_restore.lua")));
    }

    // DB 权威校验 + 条件扣库存 + 写订单/明细
    // 唯一索引 uk_seckill_user_product 兜底一人一单
    @Transactional(rollbackFor = Exception.class)
    public Order createSeckillOrder(Long userId, Long productId, Long addressId) {
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw new BusinessException("商品不存在");
        }
        if (!SeckillFlag.YES.getCode().equals(product.getIsSeckill())) {
            throw new BusinessException("商品不存在或非秒杀商品");
        }
        if (!ProductShelfStatus.ON_SHELF.getCode().equals(product.getStatus())) {
            throw new BusinessException("商品已下架");
        }
        LocalDateTime now = LocalDateTime.now();
        if (product.getSeckillStartTime() == null || product.getSeckillEndTime() == null
                || product.getSeckillStartTime().isAfter(now)
                || product.getSeckillEndTime().isBefore(now)) {
            throw new BusinessException("秒杀时间不在有效期内");
        }

        Address address = addressService.getById(addressId);
        if (address == null || !address.getUserId().equals(userId)) {
            throw new BusinessException("收货地址不合法");
        }

        int rows = productMapper.decreaseSeckillStockDirect(productId);
        if (rows == 0) {
            throw new BusinessException("库存不足");
        }

        Order order = buildSeckillOrder(userId, product, address);
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            if (isSeckillSlotConflict(e)) {
                log.warn("{}【限购兜底】数据库唯一索引拦下重复抢购，userId={}, productId={}",
                        LOG_PREFIX, userId, productId);

                throw new BusinessException(ResultCode.SECKILL_REPEAT, "您已参与过该秒杀活动");
            }

            throw e;
        }
        orderItemMapper.insert(buildSeckillOrderItem(order, product));

        log.info("{}秒杀订单落库成功，orderId={}, orderNo={}, userId={}, productId={}",
                LOG_PREFIX, order.getId(), order.getOrderNo(), userId, productId);
        return order;
    }

    public void sendSeckillTimeoutDelayMessage(Long orderId) {
        rocketMQTemplate.syncSend(
                OrderConstants.ORDER_TIMEOUT_TOPIC,
                MessageBuilder.withPayload(String.valueOf(orderId)).build(),
                rocketMQTemplate.getProducer().getSendMsgTimeout(),
                SeckillConstants.SECKILL_TIMEOUT_DELAY_LEVEL
        );
        log.info("{}秒杀订单超时延迟消息已发送，orderId={}, delayLevel={}",
                LOG_PREFIX, orderId, SeckillConstants.SECKILL_TIMEOUT_DELAY_LEVEL);
    }

    public void writeSuccessResult(String requestId, Long orderId, String orderNo) {
        SeckillResultVo vo = SeckillResultVo.success(orderId, orderNo);
        stringRedisTemplate.opsForValue().set(resultKey(requestId),
                JSON.toJSONString(vo), SECKILL_RESULT_MINUTES, TimeUnit.MINUTES);
        log.info("{}写入秒杀成功结果，requestId={}, orderId={}", LOG_PREFIX, requestId, orderId);
    }

    public void writeFailResult(String requestId, String reason) {
        SeckillResultVo vo = SeckillResultVo.fail(reason);
        stringRedisTemplate.opsForValue().set(resultKey(requestId),
                JSON.toJSONString(vo), SECKILL_RESULT_MINUTES, TimeUnit.MINUTES);
        log.info("{}写入秒杀失败结果，requestId={}, reason={}", LOG_PREFIX, requestId, reason);
    }

    public void rollbackRedisStock(Long productId, Integer quantity) {
        stringRedisTemplate.execute(stockRestoreScript,
                Collections.singletonList(SECKILL_STOCK + ":" + productId),
                String.valueOf(quantity));
    }

    private static final String UK_SECKILL_USER_PRODUCT = "uk_seckill_user_product";

    private boolean isSeckillSlotConflict(DuplicateKeyException e) {
        String message = e.getMostSpecificCause().getMessage();
        return message != null && message.contains(UK_SECKILL_USER_PRODUCT);
    }

    private String resultKey(String requestId) {
        return SECKILL_RESULT + ":" + requestId;
    }

    private Order buildSeckillOrder(Long userId, Product product, Address address) {
        if (product.getSeckillPrice() == null) {
            throw new BusinessException("秒杀商品价格配置异常");
        }
        Order order = new Order();
        order.setOrderNo(orderNoGenerator.generate(SECKILL_ORDER_NO_PREFIX));
        order.setUserId(userId);
        order.setAddressId(address.getId());

        order.setReceiverName(address.getReceiverName());
        order.setReceiverPhone(address.getReceiverPhone());
        order.setReceiverProvince(address.getProvince());
        order.setReceiverCity(address.getCity());
        order.setReceiverDistrict(address.getDistrict());
        order.setReceiverDetailAddress(address.getDetailAddress());

        order.setTotalAmount(product.getSeckillPrice());
        order.setPayAmount(product.getSeckillPrice());
        order.setStatus(OrderStatus.WAIT_PAY.getCode());
        order.setOrderType(ORDER_TYPE_SECKILL);
        order.setIsSeckill(SeckillFlag.YES.getCode());

        order.setSeckillProductId(product.getId());
        order.setVersion(0);
        return order;
    }

    private OrderItem buildSeckillOrderItem(Order order, Product product) {
        OrderItem item = new OrderItem();
        item.setOrderId(order.getId());
        item.setProductId(product.getId());
        item.setProductName(product.getName());
        item.setProductImage(product.getImage());
        item.setProductPrice(product.getSeckillPrice());
        item.setQuantity(SeckillConstants.SECKILL_ORDER_QUANTITY);
        item.setSubtotal(product.getSeckillPrice());
        return item;
    }
}
