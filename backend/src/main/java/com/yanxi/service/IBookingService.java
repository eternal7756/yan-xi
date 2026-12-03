package com.yanxi.service;

import com.yanxi.dto.Result;
import com.yanxi.entity.Booking;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 */
public interface IBookingService extends IService<Booking> {

    /**
     * 抢座下单（Lua 原子预校验 + Redis Stream 异步落库）。
     *
     * @param slotId 抢座时段 id
     * @return 成功返回订单ID，失败返回错误信息
     */
    Result grabSlot(Long slotId);

    /**
     * 事务落库：一人一单检查 + 乐观锁扣库存（CAS）+ 建单。
     * <p>声明在接口上，是为了让调用方能通过 AOP 代理（AopContext.currentProxy()）调用，
     * 从而让 {@code @Transactional} 生效。
     */
    void createBooking(Booking order);

    /**
     * 我的预约列表：按当前登录用户查询订单，并关联出时段与学习空间信息。
     */
    Result listMyBookings();

    /**
     * 到店核销：按核销码校验并把订单从「已支付待核销(2)」置为「已核销(3)」，状态 CAS 防并发重复核销。
     */
    Result verify(String verifyCode);

    /**
     * 伪支付（演示用，无真实支付网关）：把订单从「待支付(1)」CAS 到「已支付待核销(2)」并写支付时间。
     * <p>状态 CAS 保证：① 只能支付自己的待支付订单；② 与超时关单(1→4)竞态时只有一个能成功；
     * ③ 重复支付幂等（第二次状态已是 2，直接提示）。
     */
    Result pay(Long orderId);
}
