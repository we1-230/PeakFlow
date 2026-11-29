package com.zhou.peakflow.service;

import com.zhou.peakflow.dto.order.SeckillOrderDto;
import com.zhou.peakflow.dto.product.AddSeckillProductDto;
import com.zhou.peakflow.dto.product.SelectProductDto;
import com.zhou.peakflow.dto.product.UpdateSeckillProductDto;
import com.zhou.peakflow.pojo.Product;
import com.zhou.peakflow.vo.PageVo;
import com.zhou.peakflow.vo.SeckillResultVo;

public interface SeckillOrderService {
    String seckill(Long userId, SeckillOrderDto seckillOrderDto);

    SeckillResultVo getSeckillResult(String requestId);

    PageVo<Product> getSeckillProducts(SelectProductDto dto);

    Product getProductDetail(Long productId);

    void addProduct(AddSeckillProductDto dto);

    void updateProduct(UpdateSeckillProductDto dto);

    void deleteProduct(Long id);

    void updateStatus(Long id, Integer status);

    void rollbackRedisStock(Long productId, Integer quantity);

    void releasePurchaseGate(Long userId, Long productId);

    void preheatAllSeckillCache();
}
