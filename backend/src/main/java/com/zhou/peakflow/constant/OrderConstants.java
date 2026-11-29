package com.zhou.peakflow.constant;

public final class OrderConstants {
    private OrderConstants() {
    }

    public static final long ORDER_TIMEOUT_MINUTES = 30;

    public static final long PAY_RECORD_VALID_MINUTES = 15;

    public static final int AUTO_CONFIRM_RECEIPT_DAYS = 7;

    public static final int SWEEP_BATCH_SIZE = 200;

    public static final String ORDER_NO_PREFIX = "ORD";

    public static final String SECKILL_ORDER_NO_PREFIX = "SKO";

    public static final int MAX_ORDER_ITEMS = 10;

    public static final int MAX_PRODUCT_QUANTITY = 10;

    public static final int ORDER_TYPE_NORMAL = 0;

    public static final int ORDER_TYPE_SECKILL = 1;

    public static final long LOCK_WAIT_SECONDS = 3;

    public static final long LOCK_HOLD_SECONDS = 10;

    public static final String SECKILL_TOPIC = "seckill_topic";

    public static final String ORDER_TIMEOUT_TOPIC = "order_timeout_topic";

    public static final String ORDER_TIMEOUT_CONSUMER_GROUP = "order-timeout-consumer-group";

    public static final int ORDER_TIMEOUT_DELAY_LEVEL = 16;
}
