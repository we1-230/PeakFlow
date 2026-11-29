package com.zhou.peakflow.service;

import com.zhou.peakflow.pojo.Cart;
import java.util.List;

public interface CartService {
    void addToCart(Long userId, Long productId, Integer quantity);

    void updateQuantity(Long userId, Long productId, Integer quantity);

    void removeFromCart(Long userId, Long productId);

    void clearCart(Long userId);

    List<Cart> getCartList(Long userId);

    void removeProductsFromCart(Long userId, List<Long> productIds);

    void selectProduct(Long userId, Long productId, Integer selected);

    List<Cart> getSelectedProducts(Long userId);
}
