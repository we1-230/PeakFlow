package com.zhou.peakflow.constant;

public final class RedisKeyConstant {
    private RedisKeyConstant() {
    }

    public static final String PRODUCT_DETAIL = "product:detail";

    public static final String SECKILL_PRODUCT_DETAIL = "seckill:product:detail";

    public static final String PRODUCT_PAGE = "product:page";

    public static final String SECKILL_PRODUCT_PAGE = "seckill:product:page";

    public static final String PRODUCT_CATEGORY = "product:category";

    public static final String PRODUCT_SECKILL_LIST = "product:seckill:list";

    public static final String CART = "cart";

    public static final String CART_UNSELECTED = "cart:unselected";

    public static final String LOGIN_USER = "login:user";

    public static final String LOGIN_FAIL = "login:fail";

    public static final String LOGIN_LOCK = "login:lock";

    public static final String TOKEN_BLACKLIST = "token:blacklist";

    public static final String CAPTCHA_REDIS_PREFIX = "captcha:";

    public static final String ORDER_PREFIX = "order:detail";

    public static final String ORDER_SUBMIT = "order:submit";

    public static final String ORDER_TIMEOUT = "order:timeout";

    public static final String ORDER_SEQ = "order:seq";

    public static final String USER_ORDERS = "user:orders";

    public static final String NULL_ORDER = "null:order";

    public static final String ORDER_LOCK = "order:lock";

    public static final String SECKILL_STOCK = "seckill:stock";

    public static final String SECKILL_RESULT = "seckill:result";

    public static final String SECKILL_ORDER_LOCK = "seckill:order:lock";

    public static final String SECKILL_USER_PREFIX = "seckill:user";

    public static final String SECKILL_ORDER_SUCCESS = "seckill:order:success";

    public static final String SECKILL_PROCESS = "seckill:process";
}
