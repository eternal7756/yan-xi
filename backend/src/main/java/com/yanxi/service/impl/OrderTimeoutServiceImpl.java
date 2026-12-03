package com.yanxi.service.impl;

import com.yanxi.entity.Booking;
import com.yanxi.service.IBookingService;
import com.yanxi.service.IOrderTimeoutService;
import com.yanxi.service.ISlotDetailService;
import com.yanxi.utils.RedisConstants;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yanxi.mapper.BookingMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.util.Arrays;

/**
 * 订单超时关单服务（对齐付费自习室「限时支付」模式）。
 *
 * <p>抢座成功后订单是 status=1（待支付），10 分钟内未支付则由 RabbitMQ 延迟消息触发关单。
 * 核心是幂等：RabbitMQ 消费者可能重复投递，同一订单不能重复回滚库存。
 * 用「状态 CAS」把关单资格收敛到一条路径：
 * <ol>
 *   <li>{@code UPDATE tb_booking SET status=4 WHERE id=? AND status=1} —— 只有仍处"待支付"
 *       的订单才更新成功，返回 true；已支付(2)/已核销(3)/已取消(4)/已过期(7)直接跳过。</li>
 *   <li>这一点很关键：用户若已在 10 分钟内支付（status=2），延迟消息到期后照样进死信队列，
 *       但这里一查状态不是 1 就跳过——不关单、不回滚。MQ 不支持撤消息，靠状态机兜底。</li>
 *   <li>CAS 成功后才回滚 DB 库存 + Redis 库存 + 一人一单标记，保证最多回滚一次。</li>
 * </ol>
 *
 * <p>回滚用独立的 cancel.lua，不碰 grab.lua（后者只做购买资格校验）。
 */
@Slf4j
@Service
public class OrderTimeoutServiceImpl extends ServiceImpl<BookingMapper, Booking> implements IOrderTimeoutService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private ISlotDetailService grabSlotService;

    private DefaultRedisScript<Long> cancelScript;

    @PostConstruct
    public void init() {
        cancelScript = new DefaultRedisScript<>();
        cancelScript.setScriptSource(new ResourceScriptSource(new ClassPathResource("cancel.lua")));
        cancelScript.setResultType(Long.class);
    }

    @Override
    @Transactional
    public boolean cancelTimeoutOrder(Long orderId) {
        Booking order = getById(orderId);
        if (order == null) {
            log.warn("超时关单：订单不存在，orderId={}", orderId);
            return true; // 订单不存在视为无需处理，避免消息反复重试
        }
        Integer status = order.getStatus();
        if (status != null && status != 1) {
            // 已支付(2)/已核销(3)/已取消(4)/已过期(7)/其它状态 → 幂等跳过，不回滚
            // 特别注意 status=2：用户已在 10 分钟内支付，消息到期也照样跳过，不关单
            log.info("超时关单：订单状态={}，跳过（幂等）orderId={}", status, orderId);
            return true;
        }

        // 1. 状态 CAS：只有 status=1（待支付）才改成 4（已取消），拿到唯一关单资格
        boolean cas = lambdaUpdate()
                .eq(Booking::getId, orderId)
                .eq(Booking::getStatus, 1)
                .set(Booking::getStatus, 4)
                .update();
        if (!cas) {
            // 并发下另一个消费者已关单，幂等跳过
            log.info("超时关单：CAS 未命中（已被其它线程关单），orderId={}", orderId);
            return true;
        }

        Long slotId = order.getSlotId();
        Long userId = order.getUserId();

        // 2. 回滚 DB 库存（乐观锁式 +1，防止库存超过初始值的极端情况由业务约束兜底）
        grabSlotService.update()
                .setSql("stock = stock + 1")
                .eq("slot_id", slotId)
                .update();

        // 3. 回滚 Redis：库存 +1 + 移除一人一单标记（cancel.lua 原子执行）
        try {
            stringRedisTemplate.execute(
                    cancelScript,
                    Arrays.asList(
                            RedisConstants.SLOT_STOCK_KEY + slotId,
                            RedisConstants.SLOT_ORDER_KEY + slotId),
                    userId.toString(), "1");
        } catch (Exception e) {
            // DB 事务已提交，Redis 回滚失败会造成不一致；抛异常让 consumer 不 ACK 重试，
            // 但 CAS 幂等保证重复消费不会再次回滚 DB，这里仅重试 Redis 部分。
            log.error("超时关单 Redis 回滚失败，orderId={} slotId={}", orderId, slotId, e);
            throw e;
        }

        log.info("超时关单成功：orderId={} slotId={} userId={}（DB库存+1、Redis库存+1、一人一单标记已移除）",
                orderId, slotId, userId);
        return true;
    }
}
