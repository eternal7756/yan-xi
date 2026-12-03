package com.yanxi.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 配置：订单超时关单的「延迟队列 + 死信队列」拓扑。
 *
 * <p>为什么需要死信队列：RabbitMQ 本身没有原生延迟队列，用「普通队列设 TTL +
 * 消息过期后转入死信交换机」来模拟。流程：
 * <pre>
 *   下单成功 → 发消息到延迟队列(带 expiration=30min)
 *        → 30 分钟无人消费、消息过期
 *        → 自动转入死信交换机 → 死信队列
 *        → 消费者监听死信队列 → 检查订单未核销则关单 + 回滚库存
 * </pre>
 *
 * <p>TTL 采用「消息级」：在发消息时用 {@code expiration} 设置每条消息的过期时间。
 * 注意队头阻塞的真相：消息级 TTL 只在消息到达队头时才检查过期，同一队列混用不同 TTL 时，
 * 队头长 TTL 的消息会挡住后面短 TTL 已过期的消息；队列级 TTL（x-message-ttl）所有消息寿命一致、
 * 由 RabbitMQ 主动扫描，反而没有队头阻塞。本项目所有订单 TTL 统一（30min），不存在不同 TTL 混用，
 * 因此没有队头阻塞问题。若将来要支持不同延迟时长，正解是「一个时长一个队列」或 x-delayed-message 插件。
 *
 * <p>本配置只负责"超时关单"，与抢座主流程的 Redis Stream 异步落库完全独立，
 * 不修改 grab.lua 的职责边界。
 */
@Configuration
public class RabbitMQConfig {

    /** 延迟队列：消息在这里"蹲"到 TTL 到期。不给队列设 TTL，改用消息级 TTL。 */
    public static final String DELAY_QUEUE = "order.delay.queue";

    /** 死信交换机：消息过期后由延迟队列转发到这里（direct 精确匹配） */
    public static final String DLX_EXCHANGE = "order.dlx.exchange";

    /** 死信队列：真正被消费者监听的队列，收到消息即代表"订单已超时" */
    public static final String DEAD_QUEUE = "order.dead.queue";

    /** 死信路由键 */
    public static final String DLX_ROUTING_KEY = "order.timeout";

    /** 订单超时时长（毫秒）。默认 30 分钟；实测时可用 --order.timeout.ms=10000 覆盖。 */
    public static final String TIMEOUT_MS_PROPERTY = "order.timeout.ms";

    /**
     * 延迟队列：绑定死信交换机，消息过期后自动转入。
     * x-dead-letter-exchange / x-dead-letter-routing-key 是死信的两大关键参数。
     */
    @Bean
    public Queue orderDelayQueue() {
        return QueueBuilder.durable(DELAY_QUEUE)
                .deadLetterExchange(DLX_EXCHANGE)
                .deadLetterRoutingKey(DLX_ROUTING_KEY)
                .build();
    }

    /** 死信交换机（direct）：只按 routingKey 精确路由 */
    @Bean
    public DirectExchange orderDlxExchange() {
        return new DirectExchange(DLX_EXCHANGE, true, false);
    }

    /** 死信队列：消费者监听它 */
    @Bean
    public Queue orderDeadQueue() {
        return QueueBuilder.durable(DEAD_QUEUE).build();
    }

    /** 把死信队列按 routingKey 绑定到死信交换机 */
    @Bean
    public Binding deadQueueBinding() {
        return BindingBuilder.bind(orderDeadQueue())
                .to(orderDlxExchange())
                .with(DLX_ROUTING_KEY);
    }
}
