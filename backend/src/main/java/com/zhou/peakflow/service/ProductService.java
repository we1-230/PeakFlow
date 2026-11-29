package com.zhou.peakflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.zhou.peakflow.dto.product.AddProductDto;
import com.zhou.peakflow.dto.product.UpdateProductDto;
import com.zhou.peakflow.pojo.Product;
import com.zhou.peakflow.vo.PageVo;

public interface ProductService extends IService<Product> {
    PageVo<Product> pageQuery(Integer pageNum, Integer pageSize, Long categoryId, String keyword);

    Product getProductDetail(Long id);

    void addProduct(AddProductDto dto);

    void updateProduct(UpdateProductDto dto);

    void deleteProduct(Long id);

    void updateStatus(Long id, Integer status);

    void clearProductListCache();

    void addProductDetailCache(Long id, Product product);

    void clearProductDetailCache(Long id);

    boolean deductStockWithOptimisticLock(Long productId, Integer quantity, Integer version);
}
