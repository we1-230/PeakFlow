package com.zhou.peakflow.constant;

public final class RegularPatterns {
    private RegularPatterns() {
    }

    public static final String USERNAME = "^[a-zA-Z0-9_\\u4e00-\\u9fa5]{2,20}$";

    public static final String PASSWORD = "^[\\u4e00-\\u9fa5a-zA-Z0-9]{2,20}$";

    public static final String NICKNAME = "^[\\u4e00-\\u9fa5a-zA-Z0-9_-]{2,10}$";

    public static final String PHONE = "^1[3-9]\\d{9}$";

    public static final String EMAIL = "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$";

    public static final String CATEGORY_NAME = "^[\\u4e00-\\u9fa5a-zA-Z0-9_\\-]{2,20}$";

    public static final String PRODUCT_NAME = "^[a-zA-Z0-9_\\u4e00-\\u9fa5\\- ]{2,30}$";

    public static final String URL = "^(http|https)://.*$";

    public static final String IP = "^(1\\d{2}|2[0-4]\\d|25[0-5]|[1-9]\\d|[1-9])\\." +
            "(1\\d{2}|2[0-4]\\d|25[0-5]|[1-9]\\d|\\d)\\." +
            "(1\\d{2}|2[0-4]\\d|25[0-5]|[1-9]\\d|\\d)\\." +
            "(1\\d{2}|2[0-4]\\d|25[0-5]|[1-9]\\d|\\d)$";
}
