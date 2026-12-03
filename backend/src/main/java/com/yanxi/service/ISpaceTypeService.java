package com.yanxi.service;

import com.yanxi.dto.Result;
import com.yanxi.entity.SpaceType;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface ISpaceTypeService extends IService<SpaceType> {
    /**
     * 查询空间类型列表（走 Redis List 缓存）
     */
    Result queryTypeList();
}
