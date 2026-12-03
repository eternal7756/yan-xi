package com.yanxi.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yanxi.entity.Slot;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * <p>
 *  Mapper 接口
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface SlotMapper extends BaseMapper<Slot> {

    List<Slot> querySlotOfSpace(@Param("spaceId") Long spaceId);
}
