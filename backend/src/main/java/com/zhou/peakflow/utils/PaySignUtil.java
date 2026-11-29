package com.zhou.peakflow.utils;

import lombok.extern.slf4j.Slf4j;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

@Slf4j
public final class PaySignUtil {
    private static final String HMAC_SHA256 = "HmacSHA256";

    public static final String SIGN_FIELD = "sign";

    private PaySignUtil() {
    }

    public static String buildSignContent(Map<String, ?> params) {
        TreeMap<String, String> sorted = new TreeMap<>();
        if (params != null) {
            for (Map.Entry<String, ?> entry : params.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();

                if (key == null || SIGN_FIELD.equalsIgnoreCase(key) || value == null) {
                    continue;
                }
                String text = String.valueOf(value);
                if (text.isEmpty()) {
                    continue;
                }
                sorted.put(key, text);
            }
        }

        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    public static String sign(Map<String, ?> params, String secret) {
        String content = buildSignContent(params);
        return hmacSha256Base64(content, secret);
    }

    public static boolean verify(Map<String, ?> params, String secret, String sign) {
        if (sign == null || sign.isEmpty()) {
            return false;
        }
        String expected = sign(params, secret);
        boolean ok = MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                sign.getBytes(StandardCharsets.UTF_8));
        if (!ok) {
            log.warn("[支付验签失败] 本地重算={}, 收到={}, 待签串={}", expected, sign, buildSignContent(params));
        }
        return ok;
    }

    private static String hmacSha256Base64(String content, String secret) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            byte[] bytes = mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(bytes);
        } catch (Exception e) {
            throw new IllegalStateException("计算支付签名失败", e);
        }
    }
}
