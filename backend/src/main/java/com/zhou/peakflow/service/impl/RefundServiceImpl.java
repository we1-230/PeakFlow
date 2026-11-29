package com.zhou.peakflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhou.peakflow.config.MockPayProperties;
import com.zhou.peakflow.config.RefundProperties;
import com.zhou.peakflow.enums.PayStatus;
import com.zhou.peakflow.enums.RefundStatus;
import com.zhou.peakflow.enums.RefundType;
import com.zhou.peakflow.dto.pay.RefundNotifyDto;
import com.zhou.peakflow.dto.refund.ApplyRefundDto;
import com.zhou.peakflow.dto.refund.RefundQueryDto;
import com.zhou.peakflow.enums.ResultCode;
import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.mapper.PayRecordMapper;
import com.zhou.peakflow.mapper.RefundRecordMapper;
import com.zhou.peakflow.pojo.PayRecord;
import com.zhou.peakflow.pojo.RefundRecord;
import com.zhou.peakflow.service.OrderService;
import com.zhou.peakflow.service.RefundService;
import com.zhou.peakflow.utils.PaySignUtil;
import com.zhou.peakflow.vo.PageVo;
import com.zhou.peakflow.vo.RefundVo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class RefundServiceImpl implements RefundService {
    private final RefundRecordMapper refundRecordMapper;
    private final PayRecordMapper payRecordMapper;
    private final RefundTxService refundTxService;
    private final OrderService orderService;
    private final RedissonClient redissonClient;
    private final MockPayProperties mockPayProperties;
    private final ObjectMapper objectMapper;

    private final RefundProperties refundProperties;

    private static final String LOG_PREFIX = "【退款服务】";

    private static final String SYSTEM_OPERATOR_NAME = "系统自动";

    private static final RestTemplate REST_TEMPLATE = buildRestTemplate();

    private static RestTemplate buildRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        return new RestTemplate(factory);
    }

    @Override
    public Long apply(Long userId, ApplyRefundDto dto) {
        if (dto == null || dto.getOrderId() == null) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "订单ID不能为空");
        }
        Long orderId = dto.getOrderId();
        log.info("{}【申请退款】userId={}, orderId={}, 退货物流={}/{}",
                LOG_PREFIX, userId, orderId,
                dto.getReturnLogisticsCompany(), dto.getReturnTrackingNo());

        String lockKey = "lock:refund:apply:" + orderId;
        RLock lock = redissonClient.getLock(lockKey);
        boolean locked = false;
        RefundRecord record;
        try {
            locked = lock.tryLock(3, 10, TimeUnit.SECONDS);
            if (!locked) {
                throw new BusinessException("操作过于频繁，请稍后重试");
            }

            record = refundTxService.doApply(userId, orderId, dto.getReason(),
                    dto.getReturnLogisticsCompany(), dto.getReturnTrackingNo());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("系统繁忙，请稍后重试");
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }

        if (RefundStatus.REFUNDING.getCode().equals(record.getStatus())) {
            requestThirdPartyRefund(record);
        }
        return record.getId();
    }

    @Override
    public void confirmReturnReceived(Long operatorId, String operatorName, Long refundId) {
        log.info("{}【确认收到退货】refundId={}, operator={}", LOG_PREFIX, refundId, operatorName);

        RefundRecord record = refundTxService.doConfirmReturnReceived(operatorId, operatorName, refundId);

        if (record == null) {
            log.info("{}退货此前已签收，本次为幂等重复调用，跳过库存回补与发起退款，refundId={}",
                    LOG_PREFIX, refundId);
            return;
        }

        log.info("{}已签收退货并完成退货入库，refundNo={}, orderId={}",
                LOG_PREFIX, record.getRefundNo(), record.getOrderId());

        requestThirdPartyRefund(record);
    }

    @Override
    public void audit(Long operatorId, String operatorName, Long refundId, boolean approved, String remark) {
        log.info("{}【审核退款】refundId={}, approved={}, auditor={}", LOG_PREFIX, refundId, approved, operatorName);

        RefundRecord approvedRecord = refundTxService.doAudit(operatorId, operatorName, refundId, approved, remark);

        if (approvedRecord != null
                && RefundStatus.REFUNDING.getCode().equals(approvedRecord.getStatus())) {
            requestThirdPartyRefund(approvedRecord);
        }
    }

    @Override
    public void cancel(Long userId, Long refundId) {
        log.info("{}【撤销退款】userId={}, refundId={}", LOG_PREFIX, userId, refundId);
        refundTxService.doCancel(userId, refundId);
    }

    @Override
    public void retry(Long operatorId, String operatorName, Long refundId) {
        log.info("{}【重试退款】refundId={}, operator={}", LOG_PREFIX, refundId, operatorName);
        RefundRecord record = refundTxService.doRetry(operatorId, operatorName, refundId);

        requestThirdPartyRefund(record);
    }

    @Override
    public void close(Long operatorId, String operatorName, Long refundId, String remark) {
        log.info("{}【作废退款】refundId={}, operator={}", LOG_PREFIX, refundId, operatorName);

        refundTxService.doClose(operatorId, operatorName, refundId, remark);
    }

    @Override
    public int sweepTimeoutRefunds(int limit) {
        int handled = 0;
        handled += sweepTimeoutApplying(limit);
        handled += sweepTimeoutWaitReturn(limit);
        alertStuckRefunding(limit);
        return handled;
    }

    private int sweepTimeoutApplying(int limit) {
        int days = refundProperties.resolveApplyingTimeoutDays();
        LocalDateTime deadline = LocalDateTime.now().minusDays(days);
        List<Long> ids = refundRecordMapper.selectTimeoutApplyingIds(deadline, limit);
        if (CollectionUtils.isEmpty(ids)) {
            return 0;
        }

        int done = 0;
        for (Long id : ids) {
            try {
                int rows = refundRecordMapper.reject(id, null, SYSTEM_OPERATOR_NAME,
                        "申请后超过 " + days + " 天未审核，系统自动驳回，如需继续请重新申请");
                if (rows > 0) {
                    done++;
                    log.info("{}退款申请超期自动驳回，refundId={}, 超期阈值={}天", LOG_PREFIX, id, days);
                }
            } catch (Exception e) {
                log.error("{}超期退款申请自动驳回失败，refundId={}", LOG_PREFIX, id, e);
            }
        }
        log.info("{}待审核超期扫描完成，候选={}，已驳回={}", LOG_PREFIX, ids.size(), done);
        return done;
    }

    private void alertStuckRefunding(int limit) {
        int stuckMinutes = refundProperties.resolveRetryDelayMinutes();
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(stuckMinutes);
        List<Long> ids = refundRecordMapper.selectStuckRefundingIds(deadline, limit);
        if (CollectionUtils.isEmpty(ids)) {
            return;
        }

        List<Long> sample = ids.size() <= 10 ? ids : ids.subList(0, 10);
        log.error("{}【退款告警】{} 笔退款单在「退款中」停留超过 {} 分钟，需人工重试或作废，"
                        + "refundIds（前 {} 个）={}",
                LOG_PREFIX, ids.size(), stuckMinutes, sample.size(), sample);
    }

    private int sweepTimeoutWaitReturn(int limit) {
        int days = refundProperties.resolveWaitReturnTimeoutDays();
        LocalDateTime deadline = LocalDateTime.now().minusDays(days);
        List<Long> ids = refundRecordMapper.selectTimeoutWaitReturnIds(deadline, limit);
        if (CollectionUtils.isEmpty(ids)) {
            return 0;
        }

        int done = 0;
        for (Long id : ids) {
            try {
                if (refundRecordMapper.closeAbandonedWaitReturn(id,
                        "超过 " + days + " 天未寄回退货，系统自动作废该售后单") > 0) {
                    done++;
                    log.info("{}售后单超期自动作废，refundId={}, 超期阈值={}天", LOG_PREFIX, id, days);
                }
            } catch (Exception e) {
                log.error("{}售后单超期自动作废失败，refundId={}", LOG_PREFIX, id, e);
            }
        }
        log.info("{}待用户退货超期扫描完成，候选={}，已作废={}", LOG_PREFIX, ids.size(), done);
        return done;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String handleRefundNotify(RefundNotifyDto dto, String rawBody) {
        log.info("{}收到退款回调，outRefundNo={}, refundTradeNo={}, status={}, amount={}",
                LOG_PREFIX, dto.getOutRefundNo(), dto.getRefundTradeNo(), dto.getStatus(), dto.getRefundAmount());

        if (!verifySign(dto)) {
            log.error("{}退款回调验签失败，已拒绝，outRefundNo={}", LOG_PREFIX, dto.getOutRefundNo());
            return "failure";
        }

        RefundRecord record = refundRecordMapper.selectByRefundNo(dto.getOutRefundNo());
        if (record == null) {
            log.error("{}退款单不存在，拒绝处理，outRefundNo={}", LOG_PREFIX, dto.getOutRefundNo());
            return "failure";
        }

        boolean successBranch = Integer.valueOf(1).equals(dto.getStatus());

        if (RefundStatus.SUCCESS.getCode().equals(record.getStatus())) {
            log.info("{}重复回调（已退款成功），直接返回 success，outRefundNo={}", LOG_PREFIX, dto.getOutRefundNo());
            return "success";
        }
        if (!successBranch && RefundStatus.FAILED.getCode().equals(record.getStatus())) {
            log.info("{}重复回调（已记录退款失败），直接返回 success，outRefundNo={}", LOG_PREFIX, dto.getOutRefundNo());
            return "success";
        }

        boolean allowed = RefundStatus.REFUNDING.getCode().equals(record.getStatus())
                || (successBranch && RefundStatus.FAILED.getCode().equals(record.getStatus()));
        if (!allowed) {
            log.error("{}退款单状态不允许入账，status={}, 回调结果={}, outRefundNo={}",
                    LOG_PREFIX, record.getStatus(), dto.getStatus(), dto.getOutRefundNo());
            return "failure";
        }

        if (dto.getRefundAmount() == null
                || record.getRefundAmount().compareTo(dto.getRefundAmount()) != 0) {
            log.error("{}退款金额不一致，本地={}, 回调={}, outRefundNo={}",
                    LOG_PREFIX, record.getRefundAmount(), dto.getRefundAmount(), dto.getOutRefundNo());
            return "failure";
        }

        String content = truncate(rawBody, 1000);

        if (successBranch) {
            return handleRefundSuccess(record, dto, content);
        }
        return handleRefundFailure(record, dto, content);
    }

    private String handleRefundSuccess(RefundRecord record, RefundNotifyDto dto, String content) {
        int rows = refundRecordMapper.markRefundSuccess(
                dto.getOutRefundNo(), dto.getRefundTradeNo(), content);
        if (rows == 0) {
            RefundRecord latest = refundRecordMapper.selectByRefundNo(dto.getOutRefundNo());
            if (latest != null && RefundStatus.SUCCESS.getCode().equals(latest.getStatus())) {
                log.warn("{}并发回调，退款单已被其他请求处理，outRefundNo={}",
                        LOG_PREFIX, dto.getOutRefundNo());
                return "success";
            }
            log.error("{}退款单入账失败但收到成功回调，需人工介入！outRefundNo={}, status={}",
                    LOG_PREFIX, dto.getOutRefundNo(),
                    latest == null ? "null" : latest.getStatus());
            return "failure";
        }

        if (RefundStatus.FAILED.getCode().equals(record.getStatus())) {
            log.warn("{}【状态自愈】退款单本地曾因请求异常被判失败，但渠道确认退款成功，已修正入账，"
                            + "refundNo={}, orderId={}", LOG_PREFIX, record.getRefundNo(), record.getOrderId());
        }

        orderService.markOrderRefunded(record.getOrderId(), record.getRefundAmount(), record.getRefundType());

        syncPayRecordRefunded(record);

        log.info("{}退款成功入账完成，refundNo={}, orderId={}, amount={}",
                LOG_PREFIX, record.getRefundNo(), record.getOrderId(), record.getRefundAmount());
        return "success";
    }

    private String handleRefundFailure(RefundRecord record, RefundNotifyDto dto, String content) {
        String reason = StringUtils.hasText(dto.getReason()) ? dto.getReason() : "第三方退款失败";
        int rows = refundRecordMapper.markRefundFailed(dto.getOutRefundNo(), truncate(reason, 255), content);

        if (rows == 0) {
            RefundRecord latest = refundRecordMapper.selectByRefundNo(dto.getOutRefundNo());

            if (latest != null
                    && (RefundStatus.SUCCESS.getCode().equals(latest.getStatus())
                        || RefundStatus.FAILED.getCode().equals(latest.getStatus()))) {
                log.warn("{}并发回调或重复通知，退款单已处于终态，outRefundNo={}, status={}",
                        LOG_PREFIX, dto.getOutRefundNo(), latest.getStatus());
                return "success";
            }
            log.error("{}退款单未能置为失败但收到失败回调，需人工介入！outRefundNo={}, status={}",
                    LOG_PREFIX, dto.getOutRefundNo(), latest == null ? "null" : latest.getStatus());
            return "failure";
        }

        log.error("{}退款失败，refundNo={}, reason={}", LOG_PREFIX, record.getRefundNo(), reason);
        return "success";
    }

    @Override
    public RefundVo detail(Long userId, Long refundId) {
        RefundRecord record = refundRecordMapper.selectById(refundId);
        if (record == null) {
            throw new BusinessException(ResultCode.REFUND_NOT_FOUND);
        }

        if (!record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.REFUND_NO_PERMISSION);
        }
        return toVo(record);
    }

    @Override
    public RefundVo adminDetail(Long refundId) {
        RefundRecord record = refundRecordMapper.selectById(refundId);
        if (record == null) {
            throw new BusinessException(ResultCode.REFUND_NOT_FOUND);
        }
        return toVo(record);
    }

    @Override
    public PageVo<RefundVo> myRefunds(Long userId, RefundQueryDto queryDto) {
        queryDto.setUserId(userId);
        return pageQuery(queryDto);
    }

    @Override
    public PageVo<RefundVo> adminList(RefundQueryDto queryDto) {
        return pageQuery(queryDto);
    }

    private PageVo<RefundVo> pageQuery(RefundQueryDto queryDto) {
        Page<RefundRecord> page = new Page<>(queryDto.getPageNum(), queryDto.getPageSize());

        LambdaQueryWrapper<RefundRecord> wrapper = new LambdaQueryWrapper<RefundRecord>()
                .eq(queryDto.getUserId() != null, RefundRecord::getUserId, queryDto.getUserId())
                .eq(queryDto.getStatus() != null, RefundRecord::getStatus, queryDto.getStatus())
                .eq(StringUtils.hasText(queryDto.getRefundNo()), RefundRecord::getRefundNo, queryDto.getRefundNo())
                .eq(StringUtils.hasText(queryDto.getOrderNo()), RefundRecord::getOrderNo, queryDto.getOrderNo())
                .orderByDesc(RefundRecord::getId);

        Page<RefundRecord> result = refundRecordMapper.selectPage(page, wrapper);
        List<RefundVo> list = CollectionUtils.isEmpty(result.getRecords())
                ? Collections.emptyList()
                : result.getRecords().stream().map(this::toVo).collect(Collectors.toList());

        return new PageVo<>(list, result.getTotal(), result.getPages(),
                result.getCurrent(), result.getSize());
    }

    private void requestThirdPartyRefund(RefundRecord record) {
        String refundUrl = mockPayProperties.getRefundUrl();
        if (!StringUtils.hasText(refundUrl)) {
            log.error("{}未配置第三方退款接口地址（mock-pay.refund-url），refundNo={}",
                    LOG_PREFIX, record.getRefundNo());
            refundTxService.markRequestFailed(record.getRefundNo(), "未配置第三方退款接口地址");
            return;
        }

        long timestamp = System.currentTimeMillis();

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("out_refund_no", record.getRefundNo());
        params.put("out_trade_no", record.getOutTradeNo());
        params.put("refund_amount", record.getRefundAmount().toPlainString());
        params.put("notify_url", mockPayProperties.getRefundNotifyUrl());
        params.put("timestamp", timestamp);
        params.put("sign", PaySignUtil.sign(params, mockPayProperties.getSecretKey()));

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(params, headers);

            String resp = REST_TEMPLATE.postForObject(refundUrl, entity, String.class);
            log.info("{}第三方退款接口应答：refundNo={}, resp={}", LOG_PREFIX, record.getRefundNo(), resp);

            AcceptResult acceptResult = parseAcceptResult(resp);
            if (acceptResult == AcceptResult.REJECTED) {
                refundTxService.markRequestFailed(record.getRefundNo(),
                        "第三方拒绝受理：" + truncate(resp, 200));
            } else if (acceptResult == AcceptResult.UNKNOWN) {
                log.warn("{}无法判定第三方是否已受理退款，保留「退款中」交由回调或兜底重发收敛，"
                                + "refundNo={}, resp={}",
                        LOG_PREFIX, record.getRefundNo(), truncate(resp, 200));
            }
        } catch (Exception e) {
            log.error("{}调用第三方退款接口异常，refundNo={}", LOG_PREFIX, record.getRefundNo(), e);
            refundTxService.markRequestFailed(record.getRefundNo(),
                    "调用第三方退款接口异常：" + truncate(e.getMessage(), 200));
        }
    }

    private enum AcceptResult {
        ACCEPTED,

        REJECTED,

        UNKNOWN
    }

    @SuppressWarnings("unchecked")
    private AcceptResult parseAcceptResult(String resp) {
        if (!StringUtils.hasText(resp)) {
            return AcceptResult.UNKNOWN;
        }
        try {
            Map<String, Object> map = objectMapper.readValue(resp, Map.class);
            if (!map.containsKey("success")) {
                return AcceptResult.UNKNOWN;
            }
            return Boolean.TRUE.equals(map.get("success"))
                    ? AcceptResult.ACCEPTED
                    : AcceptResult.REJECTED;
        } catch (Exception e) {
            return AcceptResult.UNKNOWN;
        }
    }

    private boolean verifySign(RefundNotifyDto dto) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("out_refund_no", dto.getOutRefundNo());
        params.put("refund_trade_no", dto.getRefundTradeNo());
        params.put("out_trade_no", dto.getOutTradeNo());
        params.put("refund_amount", dto.getRefundAmount() == null ? null : dto.getRefundAmount().toPlainString());
        params.put("status", dto.getStatus());
        params.put("reason", dto.getReason());
        params.put("timestamp", dto.getTimestamp());
        return PaySignUtil.verify(params, mockPayProperties.getSecretKey(), dto.getSign());
    }

    private void syncPayRecordRefunded(RefundRecord record) {
        String outTradeNo = record.getOutTradeNo();

        int payRows = payRecordMapper.markRefunded(outTradeNo);
        if (payRows > 0) {
            log.info("{}支付流水已置为已退款，outTradeNo={}", LOG_PREFIX, outTradeNo);
            return;
        }

        PayRecord pay = payRecordMapper.selectByOutTradeNo(outTradeNo);
        if (pay == null) {
            log.error("{}支付流水不存在，需人工介入！refundNo={}, outTradeNo={}",
                    LOG_PREFIX, record.getRefundNo(), outTradeNo);
        } else if (PayStatus.REFUNDED.getCode().equals(pay.getStatus())) {
            log.info("{}支付流水已是已退款（重复回调，幂等），outTradeNo={}", LOG_PREFIX, outTradeNo);
        } else {
            log.error("{}【数据不一致】退款单已成功但支付流水未置为已退款，需人工介入！"
                            + "refundNo={}, outTradeNo={}, payStatus={}",
                    LOG_PREFIX, record.getRefundNo(), outTradeNo, pay.getStatus());
        }
    }

    private RefundVo toVo(RefundRecord record) {
        RefundStatus status = RefundStatus.fromCode(record.getStatus());
        RefundType type = RefundType.fromCode(record.getRefundType());

        boolean canConfirmReturn = RefundType.isReturnAndRefund(record.getRefundType())
                && RefundStatus.canConfirmReturn(record.getStatus());

        boolean canCancel = RefundStatus.canCancel(record.getStatus());

        return RefundVo.builder()
                .id(record.getId())
                .refundNo(record.getRefundNo())
                .orderId(record.getOrderId())
                .orderNo(record.getOrderNo())
                .refundAmount(record.getRefundAmount())
                .refundType(record.getRefundType())
                .refundTypeDesc(type == null ? "未知" : type.getDesc())
                .refundChannel(record.getRefundChannel())
                .reason(record.getReason())
                .returnLogisticsCompany(record.getReturnLogisticsCompany())
                .returnTrackingNo(record.getReturnTrackingNo())
                .returnReceivedTime(record.getReturnReceivedTime())
                .status(record.getStatus())
                .statusDesc(status == null ? "未知" : status.getDesc())
                .auditorName(record.getAuditorName())
                .auditTime(record.getAuditTime())
                .auditRemark(record.getAuditRemark())
                .failReason(record.getFailReason())
                .refundTradeNo(record.getRefundTradeNo())
                .applyTime(record.getApplyTime())
                .refundTime(record.getRefundTime())
                .canConfirmReturn(canConfirmReturn)
                .canCancel(canCancel)
                .canRetry(RefundStatus.canRetry(record.getStatus()))
                .canClose(RefundStatus.canClose(record.getStatus()))
                .build();
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}
