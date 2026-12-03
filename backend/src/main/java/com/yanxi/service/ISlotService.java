package com.yanxi.service;

import com.yanxi.dto.Result;
import com.yanxi.entity.Slot;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface ISlotService extends IService<Slot> {

    Result querySlotOfSpace(Long spaceId);

    void addSlotDetail(Slot slot);
}
