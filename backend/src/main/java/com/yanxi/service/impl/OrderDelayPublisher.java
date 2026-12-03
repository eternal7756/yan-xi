package com.yanxi.service.impl;

import com.yanxi.config.RabbitMQConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 订单延迟消息发布者：抢座落库成功后，发一条"延迟消息"到延迟队列。
 * 消息在队列里等待 TTL 到期 → 自动转入死信队列 → 触发超时关单。
 *
 * <p>语义对齐付费自习室「限时支付」：抢座后 10 分钟内未支付则释放座位。
 */
@Slf4j
@Component
public class OrderDelayPublisher {

    private final RabbitTemplate rabbitTemplate;

    /** 支付超时时长(ms)，默认 10 分钟；实测时可用 --order.timeout.ms=10000 覆盖 */
    private final long timeoutMs;

    public OrderDelayPublisher(RabbitTemplate rabbitTemplate,
                               @Value("${" + RabbitMQConfig.TIMEOUT_MS_PROPERTY + ":600000}") long timeoutMs) {
        this.rabbitTemplate = rabbitTemplate;
        this.timeoutMs = timeoutMs;
    }

    /**
     * 发延迟消息。用消息级 TTL（expiration）为每条消息设置过期时间。
     * 注意：队头阻塞并不是靠"用消息级"来避免的——恰恰相反，消息级 TTL 只在消息到达队头时
     * 才检查过期，同一队列混用不同 TTL 时才会队头阻塞。本项目所有订单 TTL 统一，
     * 不存在混用，所以没有该问题。要支持不同延迟时长应使用不同队列或 x-delayed-message 插件。
     */
    public void publish(Long orderId) {
        MessagePostProcessor ttlSetter = message -> {
            message.getMessageProperties().setExpiration(String.valueOf(timeoutMs));
            return message;
        };
        // 用 4 参数重载明确指定 exchange=""（默认交换机）、routingKey=队列名，
        // 避免 3 参数重载的歧义（第2个String既像routingKey又像消息体）
        rabbitTemplate.convertAndSend("", RabbitMQConfig.DELAY_QUEUE, String.valueOf(orderId), ttlSetter);
        log.info("订单延迟消息已发送：orderId={} TTL={}ms → 到期后进死信队列触发关单", orderId, timeoutMs);
    }
}
