package com.yanxi.task;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.yanxi.entity.Booking;
import com.yanxi.entity.SlotDetail;
import com.yanxi.service.IBookingService;
import com.yanxi.service.ISlotDetailService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 预约过期 worker：把「已支付待核销(2)」但预约时段已结束的订单，定时改为「已过期(7)」。
 *
 * <p>为什么需要它：一张抢座时段 = 某天某时段的一个座位（slotDate/slotStart/slotEnd）。
 * 用户支付后若整个时段都过去了还没到店核销，这个预约就永远不可能再核销了——
 * 它不是"未支付关单"（那种要回滚库存让别人能再抢），时段已经过去，回滚库存没有意义，
 * 所以只把状态流转到 7，作为爽约记录，不动库存。
 *
 * <p>为什么用定时任务而不是延迟消息：时段可能是几天后，发一条几天的延迟消息会长期堆积在
 * RabbitMQ 里；且过期不需要秒级精确，分钟级扫描足够。项目里 FeedPushWorker 已有
 * {@code @Scheduled} 先例，沿用同一模式，代码量小。
 *
 * <p>状态 CAS：{@code WHERE id=? AND status=2 SET status=7}——和核销(2→3)竞态时，
 * 谁先执行谁赢：核销赢了则状态变 3，worker 的 CAS 未命中跳过；worker 赢了则变 7，
 * 用户再来核销时 verify() 查到 status≠2 会拒绝。杜绝"过期了还能核销"。
 */
@Slf4j
@Component
public class OrderExpireWorker {

    /** 已支付待核销 */
    private static final int STATUS_PAYED = 2;
    /** 已过期 */
    private static final int STATUS_EXPIRED = 7;

    @Resource
    private IBookingService bookingService;
    @Resource
    private ISlotDetailService grabSlotService;

    /**
     * 每 5 分钟扫一次（可用 --order.expire.scan.ms=3000 覆盖，便于演示/测试）。
     * fixedDelay 保证上一轮跑完才开启下一轮，不会并发扫。
     */
    @Scheduled(fixedDelayString = "${order.expire.scan.ms:300000}")
    public void expireOverdueBookings() {
        // 1. 批量取已支付待核销的订单（限 500 条，避免一次扫太多）
        List<Booking> payed = bookingService.list(
                new QueryWrapper<Booking>().eq("status", STATUS_PAYED).last("LIMIT 500"));
        if (payed == null || payed.isEmpty()) {
            return;
        }

        // 2. 批量查时段，组装 slotId → 时段，避免逐条查库 N+1
        List<Long> slotIds = payed.stream()
                .map(Booking::getSlotId).distinct().collect(Collectors.toList());
        List<SlotDetail> slots = grabSlotService.listByIds(slotIds);
        if (slots == null || slots.isEmpty()) {
            return;
        }
        Map<Long, SlotDetail> slotMap = slots.stream()
                .collect(Collectors.toMap(SlotDetail::getSlotId, Function.identity(), (a, b) -> a));

        // 3. 逐个判断时段是否已结束，CAS 改 7（不回滚库存）
        LocalDateTime now = LocalDateTime.now();
        int expired = 0;
        for (Booking b : payed) {
            SlotDetail sc = slotMap.get(b.getSlotId());
            if (sc == null || sc.getSlotDate() == null || sc.getSlotEnd() == null) {
                continue; // 非时段时段 / 老数据，跳过
            }
            LocalDateTime slotEnd = LocalDateTime.of(sc.getSlotDate(), sc.getSlotEnd());
            if (now.isBefore(slotEnd)) {
                continue; // 时段还没结束
            }
            boolean ok = bookingService.lambdaUpdate()
                    .eq(Booking::getId, b.getId())
                    .eq(Booking::getStatus, STATUS_PAYED) // CAS：只改仍是待核销的
                    .set(Booking::getStatus, STATUS_EXPIRED)
                    .update();
            if (ok) {
                expired++;
                log.info("预约已过期：orderId={} slotId={} 时段结束={}", b.getId(), b.getSlotId(), slotEnd);
            }
        }
        if (expired > 0) {
            log.info("预约过期扫描完成：本次标记 {} 笔为已过期（时段已过，不回滚库存）", expired);
        }
    }
}
