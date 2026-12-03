package com.yanxi.controller;


import com.yanxi.dto.Result;
import com.yanxi.entity.Slot;
import com.yanxi.service.ISlotService;
import org.springframework.web.bind.annotation.*;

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
@RequestMapping("/slot")
public class SlotController {

    @Resource
    private ISlotService slotService;

    /**
     * 新增座位时段
     * @param slot 座位信息
     * @return 座位id
     */
    @PostMapping
    public Result addSlot(@RequestBody Slot slot) {
        slotService.save(slot);
        return Result.ok(slot.getId());
    }

    /**
     * 新增限时抢座时段（座位/时段时段）
     * @param slot 座位信息，包含限时特价信息
     * @return 座位id
     */
    @PostMapping("limited")
    public Result addSlotDetail(@RequestBody Slot slot) {
        slotService.addSlotDetail(slot);
        return Result.ok(slot.getId());
    }

    /**
     * 查询某个学习空间的可预约时段列表
     * @param spaceId 空间id
     * @return 可预约时段列表
     */
    @GetMapping("/list/{spaceId}")
    public Result querySlotOfSpace(@PathVariable("spaceId") Long spaceId) {
       return slotService.querySlotOfSpace(spaceId);
    }
}
