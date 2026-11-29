package com.zhou.peakflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.zhou.peakflow.config.OrderRiskProperties;
import com.zhou.peakflow.constant.OrderConstants;
import com.zhou.peakflow.enums.OrderStatus;
import com.zhou.peakflow.enums.ProductShelfStatus;
import com.zhou.peakflow.enums.RefundStatus;
import com.zhou.peakflow.enums.RefundType;
import com.zhou.peakflow.enums.SeckillFlag;
import com.zhou.peakflow.dto.order.CreateOrderDto;
import com.zhou.peakflow.dto.order.OrderQueryDto;
import com.zhou.peakflow.dto.order.UpdateOrderDto;
import com.zhou.peakflow.enums.ResultCode;
import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.mapper.*;
import com.zhou.peakflow.pojo.*;
import com.zhou.peakflow.service.*;
import com.zhou.peakflow.utils.OrderNoGenerator;
import com.zhou.peakflow.vo.OrderVo;
import com.zhou.peakflow.vo.PageVo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.zhou.peakflow.constant.CacheExpireConstants.*;
import static com.zhou.peakflow.constant.RedisKeyConstant.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderServiceImpl extends ServiceImpl<OrderMapper, Order> implements OrderService {
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductService productService;
    private final ProductMapper productMapper;
    private final AddressService addressService;
    private final RocketMQTemplate rocketMQTemplate;
    private final OrderNoGenerator orderNoGenerator;
    private final StringRedisTemplate stringRedisTemplate;
    private final OrderOperationLogMapper orderOperationLogMapper;

    private final PayRecordMapper payRecordMapper;

    private final RefundRecordMapper refundRecordMapper;

    private final OrderRiskProperties orderRiskProperties;

    private final SeckillOrderService seckillOrderService;

    private static final String LOG_PREFIX = "【订单服务】";

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Order createOrder(Long userId, CreateOrderDto createOrderDto) {
        log.info("{}创建订单，userId={}, addressId={}",
                LOG_PREFIX, userId, createOrderDto.getAddressId());

        validateOrderItems(createOrderDto.getItems());
        Address address = validateAddress(userId, createOrderDto.getAddressId());

        String submitLockKey = tryAcquireSubmitLock(userId, createOrderDto.getItems());

        boolean orderCreated = false;
        try {
            checkUserUnpaidQuota(userId);

            List<OrderItem> orderItems = new ArrayList<>();
            BigDecimal totalAmount = processProducts(createOrderDto.getItems(), orderItems);

            Order order = buildAndSaveOrder(userId, createOrderDto, totalAmount, orderItems, address);
            orderCreated = true;

            try {
                sendOrderTimeoutDelayMessage(order.getId());
            } catch (Exception e) {
                log.error("{}发送订单超时消息失败，该订单无法自动关单，需人工关注，orderId={}",
                        LOG_PREFIX, order.getId(), e);
            }

            log.info("{}订单创建成功，orderId={}, orderNo={}",
                    LOG_PREFIX, order.getId(), order.getOrderNo());
            return order;
        } catch (RuntimeException e) {
            if (!orderCreated) {
                releaseSubmitLock(submitLockKey);
            }
            throw e;
        }
    }

    private void validateOrderItems(List<CreateOrderDto.OrderItemDto> items) {
        if (CollectionUtils.isEmpty(items)) {
            throw new BusinessException("订单商品不能为空");
        }
        if (items.size() > OrderConstants.MAX_ORDER_ITEMS) {
            throw new BusinessException("单笔订单最多支持" + OrderConstants.MAX_ORDER_ITEMS + "种商品");
        }
        for (CreateOrderDto.OrderItemDto item : items) {
            if (item.getProductId() == null || item.getProductId() <= 0) {
                throw new BusinessException("商品 ID 不合法");
            }
            if (item.getQuantity() == null || item.getQuantity() <= 0) {
                throw new BusinessException("商品数量必须大于 0");
            }
            if (item.getQuantity() > OrderConstants.MAX_PRODUCT_QUANTITY) {
                throw new BusinessException("单个商品数量不能超过" + OrderConstants.MAX_PRODUCT_QUANTITY);
            }
        }
        long distinct = items.stream()
                .map(CreateOrderDto.OrderItemDto::getProductId)
                .distinct()
                .count();
        if (distinct != items.size()) {
            throw new BusinessException("订单中存在重复商品");
        }
    }

    private Address validateAddress(Long userId, Long addressId) {
        if (addressId == null) {
            throw new BusinessException("收货地址不能为空");
        }
        Address address = addressService.getById(addressId);
        if (address == null || !address.getUserId().equals(userId)) {
            throw new BusinessException("地址不存在或不属于当前用户");
        }
        return address;
    }

    private BigDecimal processProducts(List<CreateOrderDto.OrderItemDto> items,
                                       List<OrderItem> orderItems) {
        List<Long> productIds = items.stream()
                .map(CreateOrderDto.OrderItemDto::getProductId)
                .collect(Collectors.toList());

        List<Product> products = productService.listByIds(productIds);
        if (products.size() != productIds.size()) {
            throw new BusinessException("部分商品不存在");
        }

        Map<Long, Integer> quantityMap = items.stream()
                .collect(Collectors.toMap(CreateOrderDto.OrderItemDto::getProductId,
                        CreateOrderDto.OrderItemDto::getQuantity));

        BigDecimal totalAmount = BigDecimal.ZERO;
        for (Product product : products) {
            Integer quantity = quantityMap.get(product.getId());

            validateProductForOrder(product, quantity);

            boolean success = productService.deductStockWithOptimisticLock(
                    product.getId(), quantity, product.getVersion());
            if (!success) {
                log.warn("{}扣减库存失败，productId={}, quantity={}, version={}",
                        LOG_PREFIX, product.getId(), quantity, product.getVersion());
                throw new BusinessException("商品" + product.getName() + "创建失败请重试");
            }

            log.info("{}扣减库存成功，productId={}, quantity={}",
                    LOG_PREFIX, product.getId(), quantity);

            BigDecimal subtotal = product.getPrice().multiply(BigDecimal.valueOf(quantity));
            totalAmount = totalAmount.add(subtotal);
            orderItems.add(buildOrderItem(product, quantity, subtotal));
        }
        return totalAmount;
    }

    private void validateProductForOrder(Product product, Integer quantity) {
        if (SeckillFlag.YES.getCode().equals(product.getIsSeckill())) {
            throw new BusinessException("秒杀商品请前往秒杀页面购买：" + product.getName());
        }
        if (quantity > OrderConstants.MAX_PRODUCT_QUANTITY) {
            throw new BusinessException("商品" + product.getName()
                    + "单次购买不能超过" + OrderConstants.MAX_PRODUCT_QUANTITY + "件");
        }
        if (product.getStock() == null || product.getStock() < quantity) {
            throw new BusinessException("商品" + product.getName() + "库存不足");
        }
        if (ProductShelfStatus.OFF_SHELF.getCode().equals(product.getStatus())) {
            throw new BusinessException("商品" + product.getName() + "已下架");
        }
    }

    private OrderItem buildOrderItem(Product product, Integer quantity, BigDecimal subtotal) {
        OrderItem orderItem = new OrderItem();
        orderItem.setProductId(product.getId());
        orderItem.setProductName(product.getName());
        orderItem.setProductImage(product.getImage());
        orderItem.setProductPrice(product.getPrice());
        orderItem.setQuantity(quantity);
        orderItem.setSubtotal(subtotal);
        return orderItem;
    }

    private String tryAcquireSubmitLock(Long userId, List<CreateOrderDto.OrderItemDto> items) {
        try {
            String key = generateOrderSubmitKey(userId, items);
            Boolean acquired = stringRedisTemplate.opsForValue()
                    .setIfAbsent(key, "1", ORDER_SUBMIT_SECONDS, TimeUnit.SECONDS);
            if (Boolean.FALSE.equals(acquired)) {
                throw new BusinessException("订单重复提交，请勿重复点击");
            }
            return key;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("{}防重提交Redis检查失败，降级放行", LOG_PREFIX, e);
            return null;
        }
    }

    private void releaseSubmitLock(String submitLockKey) {
        if (submitLockKey == null) {
            return;
        }
        try {
            stringRedisTemplate.delete(submitLockKey);
        } catch (Exception e) {
            log.warn("{}释放防重提交key失败（将等待自然过期），key={}", LOG_PREFIX, submitLockKey, e);
        }
    }

    private void checkUserUnpaidQuota(Long userId) {
        int windowDays = orderRiskProperties.resolveAbandonWindowDays();
        int abandonCount = orderMapper.countRecentTimeoutClosedByUserId(userId, windowDays);

        int effectiveQuota = orderRiskProperties.resolveEffectiveQuota(abandonCount);

        int unpaidCount = orderMapper.countUnpaidByUserId(userId);

        if (unpaidCount >= effectiveQuota) {
            log.warn("{}【下单风控】待付款订单数超限，userId={}, 当前={}, 有效配额={}, 基础配额={}, 近{}天超时未支付={}次",
                    LOG_PREFIX, userId, unpaidCount, effectiveQuota,
                    orderRiskProperties.getMaxUnpaidOrders(), windowDays, abandonCount);
            throw new BusinessException(ResultCode.ORDER_UNPAID_QUOTA_EXCEEDED,
                    "您当前有 " + unpaidCount + " 笔待支付订单（上限 " + effectiveQuota
                            + " 笔），请先完成支付或取消其中一笔后再下单");
        }
    }

    public String generateOrderSubmitKey(Long userId, List<CreateOrderDto.OrderItemDto> items) {
        String content = items.stream()
                .map(item -> item.getProductId() + "x" + item.getQuantity())
                .sorted()
                .collect(Collectors.joining(","));

        String contentHash = DigestUtils.md5DigestAsHex(
                content.getBytes(StandardCharsets.UTF_8));

        return ORDER_SUBMIT + ":" + userId + ":" + contentHash;
    }

    private Order buildAndSaveOrder(Long userId, CreateOrderDto dto,
                                    BigDecimal totalAmount, List<OrderItem> orderItems,
                                    Address address) {
        String orderNo = orderNoGenerator.generate(OrderConstants.ORDER_NO_PREFIX);
        if (address == null) {
            throw new BusinessException("地址不存在");
        }

        Order order = new Order();
        order.setOrderNo(orderNo);
        order.setUserId(userId);
        order.setAddressId(dto.getAddressId());

        order.setReceiverName(address.getReceiverName());
        order.setReceiverPhone(address.getReceiverPhone());
        order.setReceiverProvince(address.getProvince());
        order.setReceiverCity(address.getCity());
        order.setReceiverDistrict(address.getDistrict());
        order.setReceiverDetailAddress(address.getDetailAddress());

        order.setTotalAmount(totalAmount);
        order.setPayAmount(totalAmount);
        order.setStatus(OrderStatus.WAIT_PAY.getCode());
        order.setOrderType(OrderConstants.ORDER_TYPE_NORMAL);
        order.setIsSeckill(SeckillFlag.NO.getCode());
        order.setVersion(0);
        order.setRemark(dto.getRemark());

        this.save(order);

        for (OrderItem item : orderItems) {
            item.setOrderId(order.getId());
        }
        orderItemMapper.batchInsert(orderItems);

        return order;
    }

    @Override
    public void sendOrderTimeoutDelayMessage(Long orderId) {
        String messageBody = String.valueOf(orderId);
        rocketMQTemplate.syncSend(
                OrderConstants.ORDER_TIMEOUT_TOPIC,
                MessageBuilder.withPayload(messageBody).build(),
                rocketMQTemplate.getProducer().getSendMsgTimeout(),
                OrderConstants.ORDER_TIMEOUT_DELAY_LEVEL
        );
        log.info("{}订单超时延迟消息已发送，orderId={}, delayLevel={}",
                LOG_PREFIX, orderId, OrderConstants.ORDER_TIMEOUT_DELAY_LEVEL);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean timeoutCancelOrder(Long orderId) {
        log.info("{}超时关闭订单，orderId={}", LOG_PREFIX, orderId);

        Order order = this.getById(orderId);
        if (order == null) {
            log.warn("{}订单不存在，跳过关闭：orderId={}", LOG_PREFIX, orderId);
            return true;
        }
        if (order.getStatus() != OrderStatus.WAIT_PAY.getCode()) {
            log.warn("{}订单状态不允许超时关闭，orderId={}, status={}",
                    LOG_PREFIX, orderId, order.getStatus());
            return true;
        }

        PayRecord waitPay = payRecordMapper.selectWaitPayByOrderIdForUpdate(orderId);
        if (waitPay != null && !isPayRecordExpired(waitPay) && !isGraceDeadlineReached(order)) {
            log.warn("{}存在未过期的支付单，本次不关单，orderId={}, outTradeNo={}, 支付单创建时间={}",
                    LOG_PREFIX, orderId, waitPay.getOutTradeNo(), waitPay.getCreateTime());
            return false;
        }

        int rows = orderMapper.updateOrderStatus(
                orderId,
                OrderStatus.WAIT_PAY.getCode(),
                OrderStatus.CLOSED.getCode(),
                order.getVersion());
        if (rows <= 0) {
            log.warn("{}超时关闭订单失败（状态已变更），orderId={}", LOG_PREFIX, orderId);
            return true;
        }

        log.info("{}超时关闭订单成功，orderId={}", LOG_PREFIX, orderId);

        rollbackStock(order);

        closePayRecord(orderId);
        return true;
    }

    private boolean isPayRecordExpired(PayRecord pay) {
        LocalDateTime createTime = pay.getCreateTime();
        if (createTime == null) {
            log.warn("{}支付单缺少创建时间，按已过期处理，outTradeNo={}",
                    LOG_PREFIX, pay.getOutTradeNo());
            return true;
        }
        return createTime.plusMinutes(OrderConstants.PAY_RECORD_VALID_MINUTES)
                .isBefore(LocalDateTime.now());
    }

    private boolean isGraceDeadlineReached(Order order) {
        LocalDateTime createTime = order.getCreateTime();
        if (createTime == null) {
            log.warn("{}订单缺少创建时间，按已超宽限上限处理，orderId={}", LOG_PREFIX, order.getId());
            return true;
        }
        return createTime
                .plusMinutes(OrderConstants.ORDER_TIMEOUT_MINUTES)
                .plusMinutes(OrderConstants.PAY_RECORD_VALID_MINUTES)
                .isBefore(LocalDateTime.now());
    }

    @Override
    public void sweepTimeoutPendingOrders(int limit) {
        LocalDateTime deadline = LocalDateTime.now()
                .minusMinutes(OrderConstants.ORDER_TIMEOUT_MINUTES);
        List<Long> orderIds = orderMapper.selectTimeoutPendingOrderIds(deadline, limit);
        if (CollectionUtils.isEmpty(orderIds)) {
        }

        for (Long orderId : orderIds) {
            try {
                if (timeoutCancelOrder(orderId)) {
                } else {
                }
            } catch (Exception e) {
                log.error("{}兜底关单失败，orderId={}", LOG_PREFIX, orderId, e);
            }
        }

        log.info("{}兜底关单扫描完成，候选={}",
                LOG_PREFIX, orderIds.size());
    }

    @Override
    public int sweepAutoConfirmReceipt(int limit) {
        LocalDateTime deadline = LocalDateTime.now()
                .minusDays(OrderConstants.AUTO_CONFIRM_RECEIPT_DAYS);
        List<Long> orderIds = orderMapper.selectAutoConfirmOrderIds(deadline, limit);
        if (CollectionUtils.isEmpty(orderIds)) {
            return 0;
        }

        int success = 0;
        for (Long orderId : orderIds) {
            try {
                if (autoConfirmReceipt(orderId)) {
                    success++;
                }
            } catch (Exception e) {
                log.error("{}自动确认收货失败，orderId={}", LOG_PREFIX, orderId, e);
            }
        }

        log.info("{}自动确认收货扫描完成，候选={}，成功={}", LOG_PREFIX, orderIds.size(), success);
        return success;
    }

    private boolean autoConfirmReceipt(Long orderId) {
        Order order = this.getById(orderId);
        if (order == null) {
            log.warn("{}自动确认收货：订单不存在，orderId={}", LOG_PREFIX, orderId);
            return false;
        }
        if (order.getStatus() != OrderStatus.SHIPPED.getCode()) {
            log.warn("{}自动确认收货：订单状态不允许，orderId={}, status={}",
                    LOG_PREFIX, orderId, order.getStatus());
            return false;
        }

        int rows = orderMapper.completeReceiptIfNoRefund(orderId, order.getVersion());
        if (rows == 0) {
            log.warn("{}自动确认收货未生效（存在进行中退款或状态已变更），orderId={}",
                    LOG_PREFIX, orderId);
            return false;
        }

        log.info("{}订单已自动确认收货，orderId={}, orderNo={}",
                LOG_PREFIX, orderId, order.getOrderNo());
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markOrderPaid(Long orderId) {
        log.info("{}【支付入账】收到支付回调，准备把订单置为已付款，orderId={}", LOG_PREFIX, orderId);

        Order order = this.getById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }

        if (OrderStatus.PAID.getCode().equals(order.getStatus())) {
            log.info("{}【支付入账】订单已是已付款状态，幂等跳过，orderId={}", LOG_PREFIX, orderId);
            return;
        }

        if (!OrderStatus.canPay(order.getStatus())) {
            OrderStatus current = OrderStatus.fromCode(order.getStatus());
            throw new BusinessException("订单状态不允许支付入账，当前状态："
                    + (current == null ? "未知" : current.getDesc()));
        }

        int rows = orderMapper.paySuccess(orderId, order.getVersion());
        if (rows == 0) {
            log.warn("{}【支付入账】乐观锁冲突，订单状态已被并发修改，orderId={}", LOG_PREFIX, orderId);
            throw new BusinessException("订单状态已变更，请稍后重试");
        }

        log.info("{}【支付入账】订单支付入账成功，orderId={}", LOG_PREFIX, orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelOrder(Long userId, Long orderId) {
        log.info("{}取消订单，userId={}, orderId={}", LOG_PREFIX, userId, orderId);

        Order order = this.getById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (!order.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.ORDER_NO_PERMISSION);
        }

        if (!OrderStatus.canCancel(order.getStatus())) {
            throw new BusinessException("订单状态不允许取消，当前状态：" +
                    OrderStatus.fromCode(order.getStatus()).getDesc());
        }

        int updateResult = orderMapper.cancelOrder(orderId, order.getVersion());
        if (updateResult == 0) {
            log.warn("{}取消订单乐观锁冲突或状态已变更，orderId={}, version={}",
                    LOG_PREFIX, orderId, order.getVersion());
            throw new BusinessException("取消失败，订单状态已变更，请刷新后重试");
        }

        rollbackStock(order);

        closePayRecord(orderId);

        log.info("{}取消订单成功，orderId={}", LOG_PREFIX, orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markOrderRefunded(Long orderId, BigDecimal refundAmount, Integer refundType) {
        log.info("{}【退款入账】收到退款成功回调，准备把订单置为已退款，orderId={}, amount={}, refundType={}",
                LOG_PREFIX, orderId, refundAmount, refundType);

        Order order = this.getById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }

        if (OrderStatus.REFUNDED.getCode().equals(order.getStatus())) {
            log.info("{}【退款入账】订单已是已退款状态，幂等跳过，orderId={}", LOG_PREFIX, orderId);
            return;
        }

        if (!OrderStatus.canRefund(order.getStatus())) {
            OrderStatus current = OrderStatus.fromCode(order.getStatus());
            throw new BusinessException("订单状态不允许退款入账，当前状态："
                    + (current == null ? "未知" : current.getDesc()));
        }

        BigDecimal finalAmount = refundAmount != null
                ? refundAmount
                : (order.getPayAmount() != null ? order.getPayAmount() : order.getTotalAmount());

        int updateResult = orderMapper.refundOrder(orderId, order.getVersion(), finalAmount);
        if (updateResult == 0) {
            log.warn("{}【退款入账】乐观锁冲突，订单状态已被并发修改，orderId={}", LOG_PREFIX, orderId);
            throw new BusinessException("退款入账失败，订单状态已变更，请稍后重试");
        }

        if (RefundType.isReturnAndRefund(refundType)) {
            log.info("{}【退款入账】退货退款的库存在确认收到退货时已回补，此处跳过，orderId={}",
                    LOG_PREFIX, orderId);
        } else if (OrderStatus.PAID.getCode().equals(order.getStatus())) {
            rollbackStock(order);
        }

        log.info("{}【退款入账】订单已置为已退款，orderId={}, refundAmount={}",
                LOG_PREFIX, orderId, finalAmount);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void restoreStockForReturn(Long orderId) {
        Order order = this.getById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        rollbackStock(order);
        log.info("{}退货入库完成，库存已回补，orderId={}", LOG_PREFIX, orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmReceipt(Long userId, Long orderId) {
        Order order = this.getById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (!order.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.ORDER_NO_PERMISSION);
        }
        if (order.getStatus() != OrderStatus.SHIPPED.getCode()) {
            throw new BusinessException("只有已发货的订单才能确认收货");
        }

        int updateResult = orderMapper.completeReceiptIfNoRefund(orderId, order.getVersion());
        if (updateResult == 0) {
            RefundRecord processing = refundRecordMapper.selectOpenByOrderId(orderId);
            if (processing != null) {
                throw new BusinessException("该订单存在进行中的退款单，请先处理完退款");
            }
            throw new BusinessException("确认收货失败，订单状态已变更");
        }
    }

    private void closePayRecord(Long orderId) {
        try {
            int rows = payRecordMapper.closeByOrderId(orderId);
            if (rows > 0) {
                log.info("{}已同步关闭关联支付单，orderId={}", LOG_PREFIX, orderId);
            }
        } catch (Exception e) {
            log.error("{}关闭关联支付单失败，orderId={}", LOG_PREFIX, orderId, e);
        }
    }

    private void rollbackStock(Order order) {
        List<OrderItem> items = orderItemMapper.selectByOrderId(order.getId());
        if (CollectionUtils.isEmpty(items)) {
            return;
        }

        if (SeckillFlag.YES.getCode().equals(order.getIsSeckill())) {
            for (OrderItem item : items) {
                int rows = productMapper.rollbackSeckillStockByQuantity(
                        item.getProductId(), item.getQuantity());
                if (rows == 0) {
                    log.error("{}回滚秒杀库存失败，orderId={}, productId={}, quantity={}",
                            LOG_PREFIX, order.getId(), item.getProductId(), item.getQuantity());
                }

                seckillOrderService.rollbackRedisStock(item.getProductId(), item.getQuantity());

                seckillOrderService.releasePurchaseGate(order.getUserId(), item.getProductId());
            }
        } else {
            for (OrderItem item : items) {
                int rows = productMapper.rollbackStock(item.getProductId(), item.getQuantity());
                if (rows == 0) {
                    log.error("{}回滚普通库存失败，orderId={}, productId={}, quantity={}",
                            LOG_PREFIX, order.getId(), item.getProductId(), item.getQuantity());
                }
            }
        }
        log.info("{}回滚库存成功，orderId={}", LOG_PREFIX, order.getId());
    }

    @Override
    public OrderVo getOrderDetail(Long userId, Long orderId) {
        log.info("{}获取订单详情，userId={}, orderId={}", LOG_PREFIX, userId, orderId);

        Order order = this.getById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (!order.getUserId().equals(userId)) {
            throw new BusinessException("无权查看此订单");
        }

        OrderVo orderVo = buildOrderVo(order);
        if (orderVo.getStatus() == OrderStatus.WAIT_PAY.getCode()) {
            orderVo.setTimeoutRemaining(calculateTimeoutRemaining(orderVo.getCreateTime()));
        }
        return orderVo;
    }

    @Override
    public PageVo<OrderVo> getUserOrders(Long userId, OrderQueryDto queryDto) {
        log.info("{}获取用户订单列表，userId={}, pageNum={}, pageSize={}",
                LOG_PREFIX, userId, queryDto.getPageNum(), queryDto.getPageSize());

        Page<Order> page = new Page<>(queryDto.getPageNum(), queryDto.getPageSize());
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Order::getUserId, userId)
                .orderByDesc(Order::getCreateTime);

        if (queryDto.getStatus() != null) {
            wrapper.eq(Order::getStatus, queryDto.getStatus());
        }
        if (StringUtils.hasText(queryDto.getOrderNo())) {
            wrapper.eq(Order::getOrderNo, queryDto.getOrderNo());
        }

        Page<Order> orderPage = this.page(page, wrapper);
        List<Order> orders = orderPage.getRecords();

        if (CollectionUtils.isEmpty(orders)) {
            return new PageVo<>(new ArrayList<>(), 0, 0,
                    queryDto.getPageNum(), queryDto.getPageSize());
        }

        List<Long> orderIds = orders.stream().map(Order::getId).collect(Collectors.toList());
        List<OrderItem> allItems = orderItemMapper.selectByOrderIds(orderIds);
        Map<Long, List<OrderItem>> itemsMap = allItems.stream()
                .collect(Collectors.groupingBy(OrderItem::getOrderId));

        Map<Long, RefundRecord> refundMap = loadLatestRefunds(orderIds);

        List<OrderVo> orderVos = orders.stream()
                .map(order -> {
                    OrderVo vo = convertToOrderVo(order, itemsMap.get(order.getId()),
                            refundMap.get(order.getId()));
                    if (order.getStatus() == OrderStatus.WAIT_PAY.getCode()) {
                        vo.setTimeoutRemaining(calculateTimeoutRemaining(order.getCreateTime()));
                    }
                    return vo;
                })
                .collect(Collectors.toList());

        return new PageVo<>(orderVos, orderPage.getTotal(), orderPage.getPages(),
                queryDto.getPageNum(), queryDto.getPageSize());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminUpdateOrder(UpdateOrderDto updateOrderDto,
                                 Long operatorId, String operatorName) {
        log.info("{}管理员更新订单，orderId={}, operatorId={}, operatorName={}",
                LOG_PREFIX, updateOrderDto.getId(), operatorId, operatorName);

        Order order = this.getById(updateOrderDto.getId());
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }

        String oldTrackingNo = order.getTrackingNo();
        String oldLogisticsCompany = order.getLogisticsCompany();
        String oldRemark = order.getRemark();

        Integer oldStatus = order.getStatus();
        Integer newStatus = updateOrderDto.getStatus();

        if (newStatus != null && !newStatus.equals(oldStatus)) {
            OrderStatus targetStatus = OrderStatus.fromCode(newStatus);
            if (targetStatus == null) {
                throw new BusinessException("订单状态不合法");
            }

            if (!(oldStatus == OrderStatus.PAID.getCode()
                    && newStatus == OrderStatus.SHIPPED.getCode())) {
                throw new BusinessException("管理员只能将已付款订单发货，当前状态："
                        + OrderStatus.fromCode(oldStatus).getDesc());
            }

            int rows = orderMapper.shipOrderIfNoRefund(
                    order.getId(), oldStatus, newStatus, order.getVersion());

            if (rows == 0) {
                RefundRecord processing = refundRecordMapper.selectOpenByOrderId(order.getId());
                if (processing != null) {
                    RefundStatus status = RefundStatus.fromCode(processing.getStatus());
                    String desc = status == null ? "未知" : status.getDesc();
                    log.warn("{}发货失败，订单存在进行中的退款单，orderId={}, refundNo={}, refundStatus={}",
                            LOG_PREFIX, order.getId(), processing.getRefundNo(), desc);
                    throw new BusinessException(ResultCode.ORDER_STATUS_ERROR,
                            "该订单存在进行中的退款单（" + desc + "），请先处理完退款后再发货");
                }

                log.warn("{}管理员更新订单状态失败，orderId={}，状态或版本已变更",
                        LOG_PREFIX, order.getId());
                throw new BusinessException("订单状态已变更，请刷新后重试");
            }

            order.setStatus(newStatus);
            order.setShippingTime(LocalDateTime.now());
            order.setVersion(order.getVersion() + 1);

            log.info("{}管理员发货成功，orderId={}，操作人={}，{} -> {}",
                    LOG_PREFIX, order.getId(), operatorName, oldStatus, newStatus);

            saveOrderOperationLog(order, operatorId, operatorName,
                    "发货", oldStatus, newStatus, updateOrderDto.getTrackingNo());
        }

        boolean hasTrackingNo = StringUtils.hasText(updateOrderDto.getTrackingNo());
        boolean hasLogisticsCompany = StringUtils.hasText(updateOrderDto.getLogisticsCompany());
        boolean hasRemark = StringUtils.hasText(updateOrderDto.getRemark());

        if (hasTrackingNo || hasLogisticsCompany || hasRemark) {
            int rows = orderMapper.updateLogisticsInfoWithOldValue(
                    order.getId(),
                    hasTrackingNo ? updateOrderDto.getTrackingNo() : null,
                    hasTrackingNo ? oldTrackingNo : null,
                    hasLogisticsCompany ? updateOrderDto.getLogisticsCompany() : null,
                    hasLogisticsCompany ? oldLogisticsCompany : null,
                    hasRemark ? updateOrderDto.getRemark() : null,
                    hasRemark ? oldRemark : null);

            if (rows == 0) {
                log.warn("{}物流信息更新失败（旧值已变更），orderId={}",
                        LOG_PREFIX, order.getId());
                throw new BusinessException("物流信息已被其他管理员修改，请刷新后重试");
            }

            log.info("{}物流信息更新成功，orderId={}, trackingNo={}, logisticsCompany={}",
                    LOG_PREFIX, order.getId(),
                    updateOrderDto.getTrackingNo(), updateOrderDto.getLogisticsCompany());
        }

        log.info("{}管理员更新订单成功，orderId={}", LOG_PREFIX, updateOrderDto.getId());
    }
    @Override
    public PageVo<OrderVo> adminListOrders(OrderQueryDto queryDto) {
        log.info("{}管理员查询订单列表，query={}", LOG_PREFIX, queryDto);

        if (queryDto.getPageNum() == null || queryDto.getPageNum() < 1) {
            queryDto.setPageNum(1);
        }
        if (queryDto.getPageSize() == null || queryDto.getPageSize() < 1) {
            queryDto.setPageSize(10);
        }
        if (queryDto.getPageSize() > 100) {
            queryDto.setPageSize(100);
        }

        Page<Order> page = new Page<>(queryDto.getPageNum(), queryDto.getPageSize());
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<>();

        if (StringUtils.hasText(queryDto.getOrderNo())) {
            wrapper.eq(Order::getOrderNo, queryDto.getOrderNo());
        }

        if (queryDto.getUserId() != null) {
            wrapper.eq(Order::getUserId, queryDto.getUserId());
        }

        if (queryDto.getStatus() != null) {
            wrapper.eq(Order::getStatus, queryDto.getStatus());
        }

        if (queryDto.getOrderType() != null) {
            wrapper.eq(Order::getOrderType, queryDto.getOrderType());
        }

        if (queryDto.getIsSeckill() != null) {
            wrapper.eq(Order::getIsSeckill, queryDto.getIsSeckill());
        }

        if (queryDto.getCreateTimeStart() != null) {
            wrapper.ge(Order::getCreateTime, queryDto.getCreateTimeStart());
        }
        if (queryDto.getCreateTimeEnd() != null) {
            wrapper.le(Order::getCreateTime, queryDto.getCreateTimeEnd());
        }

        if (queryDto.getAmountStart() != null) {
            wrapper.ge(Order::getPayAmount, queryDto.getAmountStart());
        }
        if (queryDto.getAmountEnd() != null) {
            wrapper.le(Order::getPayAmount, queryDto.getAmountEnd());
        }

        wrapper.orderByDesc(Order::getCreateTime);

        Page<Order> orderPage = this.page(page, wrapper);
        List<Order> orders = orderPage.getRecords();

        if (CollectionUtils.isEmpty(orders)) {
            return new PageVo<>(new ArrayList<>(), 0, 0,
                    queryDto.getPageNum(), queryDto.getPageSize());
        }

        List<Long> orderIds = orders.stream()
                .map(Order::getId)
                .collect(Collectors.toList());
        List<OrderItem> allItems = orderItemMapper.selectByOrderIds(orderIds);
        Map<Long, List<OrderItem>> itemsMap = allItems.stream()
                .collect(Collectors.groupingBy(OrderItem::getOrderId));

        Map<Long, RefundRecord> refundMap = loadLatestRefunds(orderIds);

        List<OrderVo> orderVos = orders.stream()
                .map(order -> convertToOrderVo(order, itemsMap.get(order.getId()),
                        refundMap.get(order.getId())))
                .collect(Collectors.toList());

        return new PageVo<>(orderVos, orderPage.getTotal(), orderPage.getPages(),
                queryDto.getPageNum(), queryDto.getPageSize());
    }

    private void saveOrderOperationLog(Order order, Long operatorId, String operatorName,
                                       String operation, Integer oldStatus,
                                       Integer newStatus, String remark) {
        try {
            OrderOperationLog log1 = new OrderOperationLog();
            log1.setOrderId(order.getId());
            log1.setOrderNo(order.getOrderNo());
            log1.setOperatorId(operatorId);
            log1.setOperatorName(operatorName);
            log1.setOperation(operation);
            log1.setOldStatus(oldStatus);
            log1.setNewStatus(newStatus);
            log1.setRemark(remark);
            log1.setCreateTime(LocalDateTime.now());

            orderOperationLogMapper.insert(log1);

            log.info("{}订单操作日志已记录，orderId={}, operation={}, operator={}",
                    LOG_PREFIX, order.getId(), operation, operatorName);
        } catch (Exception e) {
            log.error("{}订单操作日志写入失败，orderId={}, operation={}",
                    LOG_PREFIX, order.getId(), operation, e);
        }
    }

    public OrderVo buildOrderVo(Order order) {
        List<OrderItem> items = orderItemMapper.selectByOrderId(order.getId());

        RefundRecord refund = refundRecordMapper.selectLatestByOrderId(order.getId());
        return convertToOrderVo(order, items, refund);
    }

    private Map<Long, RefundRecord> loadLatestRefunds(List<Long> orderIds) {
        if (CollectionUtils.isEmpty(orderIds)) {
            return Collections.emptyMap();
        }
        List<RefundRecord> refunds = refundRecordMapper.selectLatestByOrderIds(orderIds);
        if (CollectionUtils.isEmpty(refunds)) {
            return Collections.emptyMap();
        }

        return refunds.stream().collect(Collectors.toMap(
                RefundRecord::getOrderId, r -> r, (a, b) -> a));
    }

    private OrderVo convertToOrderVo(Order order, List<OrderItem> items, RefundRecord refund) {
        OrderVo.OrderVoBuilder builder = OrderVo.builder()
                .id(order.getId())
                .orderNo(order.getOrderNo())
                .userId(order.getUserId())
                .addressId(order.getAddressId())
                .totalAmount(order.getTotalAmount())
                .payAmount(order.getPayAmount())
                .status(order.getStatus())
                .statusDesc(OrderStatus.fromCode(order.getStatus()).getDesc())
                .orderType(order.getOrderType())
                .payTime(order.getPayTime())
                .shippingTime(order.getShippingTime())
                .completeTime(order.getCompleteTime())
                .cancelTime(order.getCancelTime())
                .createTime(order.getCreateTime())
                .trackingNo(order.getTrackingNo())
                .logisticsCompany(order.getLogisticsCompany())
                .remark(order.getRemark())
                .address(OrderVo.AddressVo.builder()
                        .receiverName(order.getReceiverName())
                        .receiverPhone(order.getReceiverPhone())
                        .fullAddress(order.getReceiverProvince()
                                + order.getReceiverCity()
                                + order.getReceiverDistrict()
                                + order.getReceiverDetailAddress())
                        .build());

        if (refund != null) {
            RefundStatus refundStatus = RefundStatus.fromCode(refund.getStatus());
            builder.refundId(refund.getId())
                    .refundNo(refund.getRefundNo())
                    .refundStatus(refund.getStatus())
                    .refundStatusDesc(refundStatus == null ? "未知" : refundStatus.getDesc())

                    .refundProcessing(RefundStatus.isOpen(refund.getStatus()));
        }

        if (!CollectionUtils.isEmpty(items)) {
            List<OrderVo.OrderItemVo> itemVos = items.stream()
                    .map(item -> OrderVo.OrderItemVo.builder()
                            .productId(item.getProductId())
                            .productName(item.getProductName())
                            .productImage(item.getProductImage())
                            .productPrice(item.getProductPrice())
                            .quantity(item.getQuantity())
                            .subtotal(item.getSubtotal())
                            .build())
                    .collect(Collectors.toList());
            builder.items(itemVos);
        }

        return builder.build();
    }

    private Long calculateTimeoutRemaining(LocalDateTime createTime) {
        LocalDateTime expireTime = createTime.plus(
                OrderConstants.ORDER_TIMEOUT_MINUTES, ChronoUnit.MINUTES);
        long remaining = LocalDateTime.now().until(expireTime, ChronoUnit.SECONDS);
        return Math.max(0, remaining);
    }
}
