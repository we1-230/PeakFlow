package com.zhou.peakflow.utils;

public final class DesensitizationUtil {
    private DesensitizationUtil() {
    }

    public static String maskPhone(String phone) {
        if (phone == null || phone.length() < 11) {
            return phone;
        }
        return phone.replaceAll("(\\d{3})\\d{4}(\\d{4})", "$1****$2");
    }

    public static String maskEmail(String email) {
        if (email == null || !email.contains("@")) {
            return email;
        }
        String[] parts = email.split("@");
        String username = parts[0];
        if (username.length() <= 2) {
            return "***@" + parts[1];
        }
        String prefix = username.substring(0, 1);
        String suffix = username.substring(username.length() - 1);
        return prefix + "***" + suffix + "@" + parts[1];
    }

    public static String maskIdCard(String idCard) {
        if (idCard == null || idCard.length() < 18) {
            return idCard;
        }
        return idCard.replaceAll("(\\d{4})\\d{10}(\\d{4})", "$1**********$2");
    }

    public static String maskBankCard(String cardNo) {
        if (cardNo == null || cardNo.length() < 16) {
            return cardNo;
        }
        return cardNo.replaceAll("(\\d{4})\\d{8,12}(\\d{4})", "$1 **** **** $2");
    }

    public static String maskToken(String token) {
        if (token == null || token.length() < 12) {
            return "***";
        }
        return token.substring(0, 6) + "****" + token.substring(token.length() - 4);
    }
}
