package com.zhou.peakflow.service.impl;

import com.zhou.peakflow.config.MockPayProperties;
import com.zhou.peakflow.config.RefundProperties;
import com.zhou.peakflow.enums.OrderStatus;
import com.zhou.peakflow.enums.RefundStatus;
import com.zhou.peakflow.enums.RefundType;
import com.zhou.peakflow.enums.ResultCode;
import com.zhou.peakflow.exception.BusinessException;
import com.zhou.peakflow.mapper.OrderMapper;
import com.zhou.peakflow.mapper.PayRecordMapper;
import com.zhou.peakflow.mapper.RefundRecordMapper;
import com.zhou.peakflow.pojo.Order;
import com.zhou.peakflow.pojo.PayRecord;
import com.zhou.peakflow.pojo.RefundRecord;
import com.zhou.peakflow.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class RefundTxService {
    private final RefundRecordMapper refundRecordMapper;
    private final PayRecordMapper payRecordMapper;
    private final OrderMapper orderMapper;
    private final RefundProperties refundProperties;
    private final MockPayProperties mockPayProperties;
    private final OrderService orderService;

    private static final String LOG_PREFIX = "【退款事务】";

    private static final String SYSTEM_AUDITOR = "系统自动审核";

    @Transactional(rollbackFor = Exception.class)
    public RefundRecord doApply(Long userId, Long orderId, String reason,
                                String returnLogisticsCompany, String returnTrackingNo) {
        log.info("{}受理退款申请，userId={}, orderId={}", LOG_PREFIX, userId, orderId);

        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (!order.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.ORDER_NO_PERMISSION);
        }

        checkRefundable(order);

        Integer refundType = RefundType.resolveByOrderStatus(order.getStatus());
        String returnCompany = null;
        String returnNo = null;

        if (RefundType.isReturnAndRefund(refundType)) {
            returnCompany = trimToNull(returnLogisticsCompany);
            returnNo = trimToNull(returnTrackingNo);
            if (returnCompany == null || returnNo == null) {
                log.warn("{}售后申请缺少退货物流信息，orderId={}, company=[{}], trackingNo=[{}]",
                        LOG_PREFIX, orderId, returnCompany, returnNo);
                throw new BusinessException(ResultCode.REFUND_RETURN_INFO_MISSING);
            }

            returnCompany = truncate(returnCompany, 64);
            returnNo = truncate(returnNo, 64);
        }

        RefundRecord open = refundRecordMapper.selectOpenByOrderId(orderId);
        if (open != null) {
            RefundStatus openStatus = RefundStatus.fromCode(open.getStatus());
            log.warn("{}订单已有未完结的退款单，拒绝重复申请，orderId={}, refundNo={}, status={}",
                    LOG_PREFIX, orderId, open.getRefundNo(), open.getStatus());
            if (RefundStatus.FAILED.getCode().equals(open.getStatus())) {
                throw new BusinessException(ResultCode.REFUND_REPEAT,
                        "该订单有一笔退款处理失败（退款单号 " + open.getRefundNo()
                                + "），请等待管理员重试或联系客服");
            }
            throw new BusinessException(ResultCode.REFUND_REPEAT,
                    "该订单已有一笔退款正在处理（"
                            + (openStatus == null ? "未知" : openStatus.getDesc()) + "），请勿重复申请");
        }

        PayRecord payRecord = payRecordMapper.selectPaidByOrderId(orderId);
        if (payRecord == null) {
            throw new BusinessException(ResultCode.REFUND_PAY_NOT_FOUND);
        }
        BigDecimal refundAmount = payRecord.getAmount();
        if (refundAmount == null || refundAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ResultCode.REFUND_AMOUNT_ERROR);
        }

        String refundNo = generateRefundNo(order);
        Integer status = autoApprove(order, refundAmount)
                ? RefundStatus.REFUNDING.getCode()
                : RefundStatus.APPLYING.getCode();

        int rows;
        try {
            rows = refundRecordMapper.insertRefundIfOrderRefundable(
                    refundNo,
                    orderId,
                    userId,
                    payRecord.getOutTradeNo(),
                    refundAmount,
                    mockPayProperties.getChannel(),
                    normalizeReason(reason),
                    status,
                    order.getVersion(),
                    refundType,
                    returnCompany,
                    returnNo);
        } catch (DuplicateKeyException e) {
            log.warn("{}并发申请退款被唯一索引拦下，orderId={}, refundNo={}", LOG_PREFIX, orderId, refundNo);
            throw new BusinessException(ResultCode.REFUND_REPEAT, "该订单已有一笔退款正在处理，请勿重复申请");
        }

        if (rows == 0) {
            log.warn("{}条件插入退款单失败，订单状态已变更，orderId={}", LOG_PREFIX, orderId);
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR, "订单状态已变更，请刷新后重试");
        }

        RefundRecord record = refundRecordMapper.selectByRefundNo(refundNo);
        log.info("{}退款单已生成，refundNo={}, orderId={}, amount={}, refundType={}, status={}",
                LOG_PREFIX, refundNo, orderId, refundAmount, refundType, status);
        return record;
    }

    @Transactional(rollbackFor = Exception.class)
    public RefundRecord doAudit(Long operatorId, String operatorName, Long refundId,
                                boolean approved, String remark) {
        RefundRecord record = refundRecordMapper.selectById(refundId);
        if (record == null) {
            throw new BusinessException(ResultCode.REFUND_NOT_FOUND);
        }

        if (!RefundStatus.canAudit(record.getStatus())) {
            RefundStatus current = RefundStatus.fromCode(record.getStatus());
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR,
                    "该退款单当前状态为「" + (current == null ? "未知" : current.getDesc()) + "」，不可审核");
        }

        String auditRemark = StringUtils.hasText(remark)
                ? remark.trim()
                : (approved ? "审核通过" : "审核驳回");

        if (approved) {
            Integer targetStatus = RefundType.isReturnAndRefund(record.getRefundType())
                    ? RefundStatus.WAIT_RETURN.getCode()
                    : RefundStatus.REFUNDING.getCode();

            int rows = refundRecordMapper.approve(refundId, operatorId, operatorName,
                    auditRemark, targetStatus);
            if (rows == 0) {
                log.warn("{}审核通过失败（状态已变更），refundId={}", LOG_PREFIX, refundId);
                throw new BusinessException(ResultCode.REFUND_STATUS_ERROR, "该退款单已被处理，请刷新后重试");
            }

            record.setStatus(targetStatus);
            record.setAuditorId(operatorId);
            record.setAuditorName(operatorName);
            record.setAuditRemark(auditRemark);
            record.setAuditTime(LocalDateTime.now());

            if (RefundStatus.REFUNDING.getCode().equals(targetStatus)) {
                log.info("{}审核通过（仅退款），准备发起第三方退款，refundNo={}, auditor={}",
                        LOG_PREFIX, record.getRefundNo(), operatorName);
            } else {
                log.info("{}审核通过（退货退款），进入待用户退货，等待商家签收后才放款，"
                                + "refundNo={}, auditor={}, 退货物流={}/{}",
                        LOG_PREFIX, record.getRefundNo(), operatorName,
                        record.getReturnLogisticsCompany(), record.getReturnTrackingNo());
            }

            orderService.restoreStockForReturn(record.getOrderId());
            return record;
        }

        int rows = refundRecordMapper.reject(refundId, operatorId, operatorName, auditRemark);
        if (rows == 0) {
            log.warn("{}审核驳回失败（状态已变更），refundId={}", LOG_PREFIX, refundId);
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR, "该退款单已被处理，请刷新后重试");
        }
        log.info("{}审核驳回，refundNo={}, auditor={}, remark={}",
                LOG_PREFIX, record.getRefundNo(), operatorName, auditRemark);
        return null;
    }

    @Transactional(rollbackFor = Exception.class)
    public void doCancel(Long userId, Long refundId) {
        RefundRecord record = refundRecordMapper.selectById(refundId);
        if (record == null) {
            throw new BusinessException(ResultCode.REFUND_NOT_FOUND);
        }
        if (!record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.REFUND_NO_PERMISSION);
        }

        if (!RefundStatus.canCancel(record.getStatus())) {
            RefundStatus current = RefundStatus.fromCode(record.getStatus());
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR,
                    "当前状态为「" + (current == null ? "未知" : current.getDesc())
                            + "」，已进入退款流程，无法撤销，请联系客服");
        }

        int rows = refundRecordMapper.cancel(refundId, "用户主动撤销申请");
        if (rows == 0) {
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR, "撤销失败，退款单已被处理");
        }
        log.info("{}用户撤销退款申请成功，refundNo={}", LOG_PREFIX, record.getRefundNo());
    }

    @Transactional(rollbackFor = Exception.class)
    public RefundRecord doConfirmReturnReceived(Long operatorId, String operatorName, Long refundId) {
        RefundRecord record = refundRecordMapper.selectById(refundId);
        if (record == null) {
            throw new BusinessException(ResultCode.REFUND_NOT_FOUND);
        }

        if (!RefundType.isReturnAndRefund(record.getRefundType())) {
            throw new BusinessException(ResultCode.REFUND_TYPE_NOT_MATCH,
                    "该退款单为「仅退款」，不存在退货，无需确认收到退货");
        }

        if (record.getReturnReceivedTime() != null) {
            log.info("{}退货已签收，幂等跳过，refundNo={}, receivedTime={}",
                    LOG_PREFIX, record.getRefundNo(), record.getReturnReceivedTime());
            return null;
        }

        if (!RefundStatus.canConfirmReturn(record.getStatus())) {
            RefundStatus current = RefundStatus.fromCode(record.getStatus());
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR,
                    "确认收货失败：退款单当前状态为「" + (current == null ? "未知" : current.getDesc())
                            + "」，只有「待用户退货」的售后退款单可以确认收到退货");
        }

        int rows = refundRecordMapper.confirmReturnReceived(refundId);
        if (rows == 0) {
            RefundRecord latest = refundRecordMapper.selectById(refundId);
            RefundStatus current = latest == null ? null : RefundStatus.fromCode(latest.getStatus());
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR,
                    "确认收货失败：退款单状态已变更为「" + (current == null ? "未知" : current.getDesc())
                            + "」，请刷新后重试");
        }

        record.setStatus(RefundStatus.REFUNDING.getCode());
        record.setReturnReceivedTime(LocalDateTime.now());
        log.info("{}已签收退货并推进到退款中，refundNo={}, orderId={}, operator={}",
                LOG_PREFIX, record.getRefundNo(), record.getOrderId(), operatorName);
        return record;
    }

    @Transactional(rollbackFor = Exception.class)
    public RefundRecord doRetry(Long operatorId, String operatorName, Long refundId) {
        RefundRecord record = refundRecordMapper.selectById(refundId);
        if (record == null) {
            throw new BusinessException(ResultCode.REFUND_NOT_FOUND);
        }
        if (!RefundStatus.canRetry(record.getStatus())) {
            RefundStatus current = RefundStatus.fromCode(record.getStatus());
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR,
                    "只有「退款失败」或「退款中」的退款单可以重试，当前状态为「"
                            + (current == null ? "未知" : current.getDesc()) + "」");
        }

        if (RefundStatus.REFUNDING.getCode().equals(record.getStatus())) {
            assertRefundingStuck(record);
        }

        int rows = refundRecordMapper.markRefunding(refundId);
        if (rows == 0) {
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR, "重试失败，退款单已被其他人处理");
        }
        record.setStatus(RefundStatus.REFUNDING.getCode());
        log.info("{}管理员重新发起退款，refundNo={}, operator={}",
                LOG_PREFIX, record.getRefundNo(), operatorName);
        return record;
    }

    private void assertRefundingStuck(RefundRecord record) {
        int delayMinutes = refundProperties.resolveRetryDelayMinutes();
        LocalDateTime stuckSince = record.getUpdateTime() != null
                ? record.getUpdateTime()
                : record.getApplyTime();
        if (stuckSince == null) {
            log.warn("{}退款单缺少时间锚点，跳过重试间隔校验，refundNo={}",
                    LOG_PREFIX, record.getRefundNo());
            return;
        }
        if (stuckSince.plusMinutes(delayMinutes).isAfter(LocalDateTime.now())) {
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR,
                    "该退款单发起不足 " + delayMinutes + " 分钟，可能仍在三方处理中，请稍后再重试");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void doClose(Long operatorId, String operatorName, Long refundId, String remark) {
        RefundRecord record = refundRecordMapper.selectById(refundId);
        if (record == null) {
            throw new BusinessException(ResultCode.REFUND_NOT_FOUND);
        }
        if (!RefundStatus.canClose(record.getStatus())) {
            RefundStatus current = RefundStatus.fromCode(record.getStatus());
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR,
                    "只有「退款失败」的退款单可以作废，当前状态为「"
                            + (current == null ? "未知" : current.getDesc()) + "」");
        }

        String closeRemark = StringUtils.hasText(remark)
                ? remark.trim()
                : "管理员作废该笔退款（渠道侧无法退回）";

        int rows = refundRecordMapper.closeFailed(refundId, operatorId, operatorName, closeRemark);
        if (rows == 0) {
            throw new BusinessException(ResultCode.REFUND_STATUS_ERROR, "作废失败，退款单已被其他人处理");
        }
        log.info("{}已作废退款单，refundNo={}, operator={}, remark={}",
                LOG_PREFIX, record.getRefundNo(), operatorName, closeRemark);
    }

    @Transactional(rollbackFor = Exception.class)
    public void markRequestFailed(String refundNo, String failReason) {
        int rows = refundRecordMapper.markRefundFailed(refundNo, truncate(failReason, 255), null);
        if (rows > 0) {
            log.warn("{}退款请求失败已落库，refundNo={}, reason={}", LOG_PREFIX, refundNo, failReason);
        }
    }

    private void checkRefundable(Order order) {
        Integer status = order.getStatus();

        if (!OrderStatus.canRefund(status)) {
            OrderStatus current = OrderStatus.fromCode(status);
            throw new BusinessException(ResultCode.REFUND_NOT_ALLOWED,
                    "当前订单状态为「" + (current == null ? "未知" : current.getDesc()) + "」，不支持退款");
        }

        if (OrderStatus.COMPLETED.getCode().equals(status)) {
            LocalDateTime anchor = order.getCompleteTime() != null
                    ? order.getCompleteTime()
                    : order.getCreateTime();

            if (anchor == null) {
                log.error("{}已完成订单缺少时间锚点（completeTime 与 createTime 均为空），"
                        + "无法判定退款窗口期，按超期处理，orderId={}", LOG_PREFIX, order.getId());
                throw new BusinessException(ResultCode.REFUND_WINDOW_EXPIRED,
                        "订单时间信息异常，暂时无法受理退款，请联系客服");
            }

            long days = refundProperties.getWindowDays() == null ? 15 : refundProperties.getWindowDays();
            if (anchor.plusDays(days).isBefore(LocalDateTime.now())) {
                log.warn("{}订单已超出退款窗口期，orderId={}, anchor={}, windowDays={}",
                        LOG_PREFIX, order.getId(), anchor, days);
                throw new BusinessException(ResultCode.REFUND_WINDOW_EXPIRED,
                        "已超过" + days + "天可退款期限，如有疑问请联系客服");
            }
        }
    }

    private boolean autoApprove(Order order, BigDecimal refundAmount) {
        if (!refundProperties.autoAuditEnabled()) return false;

        if (!OrderStatus.PAID.getCode().equals(order.getStatus())) return false;
        return refundAmount.compareTo(refundProperties.getAutoAuditAmount()) <= 0;
    }

    private String generateRefundNo(Order order) {
        return "REF" + order.getOrderNo() + "-" + System.currentTimeMillis();
    }

    private String normalizeReason(String reason) {
        if (!StringUtils.hasText(reason)) {
            return "用户申请退款";
        }
        String text = reason.trim();
        int max = refundProperties.getMaxReasonLength() == null ? 200 : refundProperties.getMaxReasonLength();
        return text.length() <= max ? text : text.substring(0, max);
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private String trimToNull(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        return text.trim();
    }
}
