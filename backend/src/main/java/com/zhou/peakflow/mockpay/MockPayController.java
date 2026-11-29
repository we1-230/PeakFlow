package com.zhou.peakflow.mockpay;

import com.zhou.peakflow.config.MockPayProperties;
import com.zhou.peakflow.utils.PaySignUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@RestController
@RequestMapping("/mock-pay")
public class MockPayController {
    private static final String LOG_PREFIX = "【MockPay 模拟第三方】";

    private static final DateTimeFormatter TRADE_NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final MockPayLedger ledger;

    private final MockPayProperties props;

    private final RestTemplate restTemplate;

    public MockPayController(MockPayProperties props, MockPayLedger ledger) {
        this.props = props;
        this.ledger = ledger;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.restTemplate = new RestTemplate(factory);
    }

    @GetMapping(value = "/cashier", produces = MediaType.TEXT_HTML_VALUE)
    public String cashier() throws IOException {
        ClassPathResource page = new ClassPathResource("static/mock-pay-cashier.html");
        String html = StreamUtils.copyToString(page.getInputStream(), StandardCharsets.UTF_8);

        return html.replace("__INJECT_MALL_RETURN_URL__", props.getReturnUrl());
    }

    @PostMapping(value = "/pay", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> pay(@RequestBody Map<String, Object> body) {
        String outTradeNo = stringValue(body.get("out_trade_no"));
        String amount = stringValue(body.get("amount"));
        String timestamp = stringValue(body.get("timestamp"));
        String sign = stringValue(body.get("sign"));

        log.info("{}收到付款请求，outTradeNo={}, amount={}", LOG_PREFIX, outTradeNo, amount);

        Map<String, Object> signParams = new LinkedHashMap<>();
        signParams.put("out_trade_no", outTradeNo);
        signParams.put("amount", amount);
        signParams.put("timestamp", timestamp);
        if (!PaySignUtil.verify(signParams, props.getSecretKey(), sign)) {
            log.error("{}商户请求验签失败，拒绝交易，outTradeNo={}", LOG_PREFIX, outTradeNo);
            return result(false, "商户签名校验失败");
        }

        String tradeNo = generateTradeNo();
        if (!ledger.markPaid(outTradeNo, tradeNo)) {
            String existTradeNo = ledger.getPaidTradeNo(outTradeNo);
            log.warn("{}重复付款请求，复用原交易号并重发通知，outTradeNo={}, tradeNo={}",
                    LOG_PREFIX, outTradeNo, existTradeNo);
            sendPayNotify(outTradeNo, existTradeNo, amount);
            return result(true, "支付成功（重复请求，已复用原交易号）");
        }

        boolean notified = sendPayNotify(outTradeNo, tradeNo, amount);
        if (!notified) {
            log.error("{}异步通知商户失败，outTradeNo={}（真实渠道会按策略重推，商户可主动查单兜底）",
                    LOG_PREFIX, outTradeNo);
            return result(true, "支付成功（商户通知将稍后重推）");
        }

        log.info("{}交易完成，outTradeNo={}, tradeNo={}", LOG_PREFIX, outTradeNo, tradeNo);
        return result(true, "支付成功");
    }

    private boolean sendPayNotify(String outTradeNo, String tradeNo, String amount) {
        long notifyTimestamp = System.currentTimeMillis();
        Map<String, Object> notifyParams = new LinkedHashMap<>();
        notifyParams.put("out_trade_no", outTradeNo);
        notifyParams.put("trade_no", tradeNo);
        notifyParams.put("amount", amount);
        notifyParams.put("status", 1);
        notifyParams.put("timestamp", notifyTimestamp);
        String notifySign = PaySignUtil.sign(notifyParams, props.getSecretKey());

        Map<String, Object> notifyBody = new LinkedHashMap<>(notifyParams);
        notifyBody.put("sign", notifySign);

        return sendNotify(notifyBody);
    }

    @PostMapping(value = "/refund", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> refund(@RequestBody Map<String, Object> body) {
        String outRefundNo = stringValue(body.get("out_refund_no"));
        String outTradeNo = stringValue(body.get("out_trade_no"));
        String refundAmount = stringValue(body.get("refund_amount"));
        String notifyUrl = stringValue(body.get("notify_url"));
        String timestamp = stringValue(body.get("timestamp"));
        String sign = stringValue(body.get("sign"));

        log.info("{}收到退款请求，outRefundNo={}, outTradeNo={}, amount={}",
                LOG_PREFIX, outRefundNo, outTradeNo, refundAmount);

        Map<String, Object> signParams = new LinkedHashMap<>();
        signParams.put("out_refund_no", outRefundNo);
        signParams.put("out_trade_no", outTradeNo);
        signParams.put("refund_amount", refundAmount);
        signParams.put("notify_url", notifyUrl);
        signParams.put("timestamp", timestamp);
        if (!PaySignUtil.verify(signParams, props.getSecretKey(), sign)) {
            log.error("{}商户退款请求验签失败，拒绝处理，outRefundNo={}", LOG_PREFIX, outRefundNo);
            return result(false, "商户签名校验失败");
        }

        String existRefundTradeNo = ledger.getRefundTradeNo(outRefundNo);
        if (existRefundTradeNo != null) {
            log.warn("{}重复退款请求，重发上次处理结果，outRefundNo={}", LOG_PREFIX, outRefundNo);
            return resendRefundResult(outRefundNo, outTradeNo, refundAmount, existRefundTradeNo, notifyUrl);
        }

        if (!ledger.isPaid(outTradeNo)) {
            log.error("{}原交易不存在或未收款，拒绝退款，outTradeNo={}", LOG_PREFIX, outTradeNo);
            return result(false, "原交易不存在或未收款");
        }

        String refundTradeNo = generateRefundTradeNo();
        if (!ledger.claimRefund(outRefundNo, refundTradeNo)) {
            String winner = ledger.getRefundTradeNo(outRefundNo);
            log.warn("{}并发退款请求已被其它实例受理，重发其结果，outRefundNo={}", LOG_PREFIX, outRefundNo);
            return resendRefundResult(outRefundNo, outTradeNo, refundAmount, winner, notifyUrl);
        }

        if (!ledger.claimTradeRefunded(outTradeNo)) {
            ledger.releaseRefund(outRefundNo);
            log.error("{}该交易已发起过退款，拒绝重复退款，outTradeNo={}", LOG_PREFIX, outTradeNo);
            return result(false, "该交易已退款，不可重复退款");
        }

        boolean notified = sendRefundResult(outRefundNo, outTradeNo, refundAmount, refundTradeNo, notifyUrl);
        if (!notified) {
            log.error("{}退款结果通知商户失败，outRefundNo={}（真实渠道会按策略重推，商户也可主动查单）",
                    LOG_PREFIX, outRefundNo);
            return result(false, "通知商户失败，请稍后重试");
        }

        log.info("{}退款处理完成，outRefundNo={}, refundTradeNo={}", LOG_PREFIX, outRefundNo, refundTradeNo);
        return result(true, "退款受理成功，结果已通知商户");
    }

    private Map<String, Object> resendRefundResult(String outRefundNo, String outTradeNo,
                                                   String refundAmount, String refundTradeNo, String notifyUrl) {
        boolean resent = sendRefundResult(outRefundNo, outTradeNo, refundAmount, refundTradeNo, notifyUrl);
        return resent
                ? result(true, "该退款单已受理，处理结果已重发")
                : result(false, "通知商户失败，请稍后重试");
    }

    private boolean sendRefundResult(String outRefundNo, String outTradeNo, String refundAmount,
                                     String refundTradeNo, String notifyUrl) {
        Map<String, Object> notifyParams = new LinkedHashMap<>();
        notifyParams.put("out_refund_no", outRefundNo);
        notifyParams.put("refund_trade_no", refundTradeNo);
        notifyParams.put("out_trade_no", outTradeNo);
        notifyParams.put("refund_amount", refundAmount);
        notifyParams.put("status", 1);
        notifyParams.put("reason", null);
        notifyParams.put("timestamp", System.currentTimeMillis());
        String notifySign = PaySignUtil.sign(notifyParams, props.getSecretKey());

        Map<String, Object> notifyBody = new LinkedHashMap<>(notifyParams);
        notifyBody.put("sign", notifySign);

        return sendRefundNotify(notifyBody, notifyUrl);
    }

    private boolean sendNotify(Map<String, Object> notifyBody) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(notifyBody, headers);

            String resp = restTemplate.postForObject(props.getNotifyUrl(), entity, String.class);
            log.info("{}商户回调应答：{}", LOG_PREFIX, resp);

            return "success".equalsIgnoreCase(resp == null ? "" : resp.trim());
        } catch (Exception e) {
            log.error("{}回调商户失败，notifyUrl={}", LOG_PREFIX, props.getNotifyUrl(), e);
            return false;
        }
    }

    private boolean sendRefundNotify(Map<String, Object> notifyBody, String notifyUrl) {
        String target = (notifyUrl == null || notifyUrl.trim().isEmpty())
                ? props.getRefundNotifyUrl()
                : notifyUrl.trim();
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(notifyBody, headers);

            String resp = restTemplate.postForObject(target, entity, String.class);
            log.info("{}商户退款回调应答：{}", LOG_PREFIX, resp);
            return "success".equalsIgnoreCase(resp == null ? "" : resp.trim());
        } catch (Exception e) {
            log.error("{}退款回调商户失败，notifyUrl={}", LOG_PREFIX, target, e);
            return false;
        }
    }

    private String generateTradeNo() {
        return "MOCK"
                + LocalDateTime.now().format(TRADE_NO_FMT)
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    }

    private String generateRefundTradeNo() {
        return "MOCKREF"
                + LocalDateTime.now().format(TRADE_NO_FMT)
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    }

    private Map<String, Object> result(boolean success, String message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("success", success);
        map.put("message", message);
        return map;
    }

    private String stringValue(Object value) {
        if (value == null) {
            return null;
        }

        if (value instanceof Double || value instanceof Float || value instanceof BigDecimal) {
            return new BigDecimal(value.toString()).setScale(2, RoundingMode.HALF_UP).toPlainString();
        }
        return String.valueOf(value);
    }
}
