package com.yanxi.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.yanxi.entity.Booking;

/**
 * 订单超时关单服务（RabbitMQ 死信队列触发）。
 */
public interface IOrderTimeoutService extends IService<Booking> {

    /**
     * 关闭超时未核销的订单并回滚库存。幂等：已关单/已核销的订单重复调用不会重复回滚。
     *
     * @param orderId 订单id
     * @return true = 处理完成（含幂等跳过）
     */
    boolean cancelTimeoutOrder(Long orderId);
}
