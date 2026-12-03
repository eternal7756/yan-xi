package com.yanxi.controller;


import com.yanxi.dto.Result;
import com.yanxi.service.IBookingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;

/**
 * <p>
 *  前端控制器
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@RestController
@RequestMapping("/booking")
public class BookingController {

    @Resource
    private IBookingService bookingService;

    @PostMapping("reserve/{id}")
    public Result reserveSlot(@PathVariable("id") Long slotId) {
        return bookingService.grabSlot(slotId);
    }

    /**
     * 我的预约列表（GET /booking/list）。
     */
    @GetMapping("list")
    public Result listMyBookings() {
        return bookingService.listMyBookings();
    }

    /**
     * 到店核销（POST /booking/verify?code=YX123456）。
     * 真实场景由商家扫码/输码完成，这里按核销码查单并置为已核销。
     */
    @PostMapping("verify")
    public Result verify(@RequestParam("code") String code) {
        return bookingService.verify(code);
    }

    /**
     * 伪支付（POST /booking/pay/{orderId}）。
     * 演示用：抢座后 10 分钟内支付，把订单从待支付(1)转为已支付待核销(2)。
     */
    @PostMapping("pay/{orderId}")
    public Result pay(@PathVariable("orderId") Long orderId) {
        return bookingService.pay(orderId);
    }
}
