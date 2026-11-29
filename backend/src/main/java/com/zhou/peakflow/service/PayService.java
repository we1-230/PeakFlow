package com.zhou.peakflow.service;

import com.zhou.peakflow.dto.pay.PayNotifyDto;
import com.zhou.peakflow.pojo.PayRecord;
import com.zhou.peakflow.vo.PrepayVo;

public interface PayService {
    PrepayVo prepay(Long userId, Long orderId);

    String handleNotify(PayNotifyDto dto, String rawBody);

    PayRecord query(Long userId, String outTradeNo);

    void closeByOrderId(Long orderId);

    int sweepExpiredPayRecords(int limit);
}
