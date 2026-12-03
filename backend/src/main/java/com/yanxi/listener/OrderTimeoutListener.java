package com.yanxi.listener;

import com.rabbitmq.client.Channel;
import com.yanxi.config.RabbitMQConfig;
import com.yanxi.service.IOrderTimeoutService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 订单超时消费者：监听死信队列，消息到达即代表"该订单已超时未核销"。
 *
 * <p>手动 ACK（application.yaml 里 acknowledge-mode=manual）：
 * 关单成功才 basicAck；失败则 basicNack 让消息重回队列，配合 yml 里的 retry 参数重试。
 * 关单服务内部用状态 CAS 保证幂等，所以重复投递不会重复回滚库存。
 */
@Slf4j
@Component
public class OrderTimeoutListener {

    private final IOrderTimeoutService orderTimeoutService;

    public OrderTimeoutListener(IOrderTimeoutService orderTimeoutService) {
        this.orderTimeoutService = orderTimeoutService;
    }

    @RabbitListener(queues = RabbitMQConfig.DEAD_QUEUE)
    public void handleTimeout(String orderIdStr, Message message, Channel channel) {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        log.info("收到订单超时消息：{}", body);
        try {
            Long orderId = Long.valueOf(body.trim());
            orderTimeoutService.cancelTimeoutOrder(orderId);
            // 处理成功，确认消息
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            log.error("订单超时关单失败，消息：{}，将重试", body, e);
            try {
                // 不 requeue：失败消息交给 RabbitMQ 的重试机制 / 死信策略，避免无限循环
                channel.basicNack(deliveryTag, false, false);
            } catch (IOException ioe) {
                log.error("basicNack 失败", ioe);
            }
        }
    }
}
