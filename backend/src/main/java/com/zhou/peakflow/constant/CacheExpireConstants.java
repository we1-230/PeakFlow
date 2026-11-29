package com.zhou.peakflow.constant;

public final class CacheExpireConstants {
    private CacheExpireConstants() {
    }

    public static final long PRODUCT_DETAIL_MINUTES = 60;

    public static final long PRODUCT_PAGE_MINUTES = 10;

    public static final long SECKILL_PRODUCT_DETAIL_MINUTES = 10;

    public static final long SECKILL_PRODUCT_PAGE_MINUTES = 10;

    public static final long CATEGORY_HOURS = 12;

    public static final long CART_DAYS = 30;

    public static final long LOGIN_USER_HOURS = 24;

    public static final long LOGIN_FAIL_MINUTES = 60;

    public static final long LOGIN_LOCK_MINUTES = 15;

    public static final int CAPTCHA_EXPIRE_SECOND = 120;

    public static final long USER_CACHE_HOURS = 2;

    public static final long ORDER_CACHE_MINUTES = 30;

    public static final long NULL_CACHE_SECONDS = 60;

    public static final long ORDER_SUBMIT_SECONDS = 10;

    public static final long ORDER_SEQ_SECONDS = 2;

    public static final long SECKILL_RESULT_SECONDS = 30;

    public static final long SECKILL_RESULT_MINUTES = 5;

    public static final long SECKILL_USER_MARK_HOURS = 12;

    public static final long SECKILL_STOCK_HOURS = 12;

    public static final long SECKILL_IDEMPOTENT_HOURS = 24;

    public static final long SECKILL_PROCESS_HOURS = 24;
}
