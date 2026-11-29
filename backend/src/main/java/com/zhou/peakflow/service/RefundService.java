package com.zhou.peakflow.service;

import com.zhou.peakflow.dto.pay.RefundNotifyDto;
import com.zhou.peakflow.dto.refund.ApplyRefundDto;
import com.zhou.peakflow.dto.refund.RefundQueryDto;
import com.zhou.peakflow.vo.PageVo;
import com.zhou.peakflow.vo.RefundVo;

public interface RefundService {
    Long apply(Long userId, ApplyRefundDto dto);

    void audit(Long operatorId, String operatorName, Long refundId, boolean approved, String remark);

    void confirmReturnReceived(Long operatorId, String operatorName, Long refundId);

    void cancel(Long userId, Long refundId);

    void retry(Long operatorId, String operatorName, Long refundId);

    void close(Long operatorId, String operatorName, Long refundId, String remark);

    String handleRefundNotify(RefundNotifyDto dto, String rawBody);

    RefundVo detail(Long userId, Long refundId);

    RefundVo adminDetail(Long refundId);

    PageVo<RefundVo> myRefunds(Long userId, RefundQueryDto queryDto);

    PageVo<RefundVo> adminList(RefundQueryDto queryDto);

    int sweepTimeoutRefunds(int limit);
}
