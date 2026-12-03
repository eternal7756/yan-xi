package com.yanxi.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yanxi.dto.Result;
import com.yanxi.entity.Slot;
import com.yanxi.mapper.SlotMapper;
import com.yanxi.entity.SlotDetail;
import com.yanxi.service.ISlotDetailService;
import com.yanxi.service.ISlotService;
import com.yanxi.utils.RedisConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.List;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class SlotServiceImpl extends ServiceImpl<SlotMapper, Slot> implements ISlotService {

    @Resource
    private ISlotDetailService grabSlotService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result querySlotOfSpace(Long spaceId) {
        // 查询座位信息
        List<Slot> slots = getBaseMapper().querySlotOfSpace(spaceId);
        // 返回结果
        return Result.ok(slots);
    }

    @Override
    @Transactional
    public void addSlotDetail(Slot slot) {
        // 保存座位
        save(slot);
        // 保存抢座信息
        SlotDetail grabSlot = new SlotDetail();
        grabSlot.setSlotId(slot.getId());
        grabSlot.setStock(slot.getStock());
        grabSlot.setBeginTime(slot.getBeginTime());
        grabSlot.setEndTime(slot.getEndTime());
        // 抢座语义：保存可预约时段（一个座位 = 一个时段）
        grabSlot.setSlotDate(slot.getSlotDate());
        grabSlot.setSlotStart(slot.getSlotStart());
        grabSlot.setSlotEnd(slot.getSlotEnd());
        grabSlotService.save(grabSlot);
        // 库存预热：新增抢座时段时把库存同步到 Redis，
        // 供 grab.lua 做原子预扣（slot:stock:{slotId} = 库存）。
        // 这样新增即生效，无需在服务启动时扫描数据库预热。
        stringRedisTemplate.opsForValue().set(
                RedisConstants.SLOT_STOCK_KEY + slot.getId(),
                slot.getStock().toString());
    }
}
