package com.zhou.peakflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.zhou.peakflow.dto.order.CreateOrderDto;
import com.zhou.peakflow.dto.order.OrderQueryDto;
import com.zhou.peakflow.dto.order.UpdateOrderDto;
import com.zhou.peakflow.pojo.Order;
import com.zhou.peakflow.vo.OrderVo;
import com.zhou.peakflow.vo.PageVo;

import java.math.BigDecimal;

public interface OrderService extends IService<Order> {
    Order createOrder(Long userId, CreateOrderDto createOrderDto);

    void markOrderPaid(Long orderId);

    void cancelOrder(Long userId, Long orderId);

    void confirmReceipt(Long userId, Long orderId);

    void markOrderRefunded(Long orderId, BigDecimal refundAmount, Integer refundType);

    void restoreStockForReturn(Long orderId);

    OrderVo getOrderDetail(Long userId, Long orderId);

    PageVo<OrderVo> getUserOrders(Long userId, OrderQueryDto queryDto);

    void adminUpdateOrder(UpdateOrderDto updateOrderDto, Long operatorId, String operatorName);

    PageVo<OrderVo> adminListOrders(OrderQueryDto queryDto);

    boolean timeoutCancelOrder(Long orderId);

    void sendOrderTimeoutDelayMessage(Long orderId);

    void sweepTimeoutPendingOrders(int limit);

    int sweepAutoConfirmReceipt(int limit);
}
