package com.yanxi.service.impl;

import com.yanxi.entity.SlotDetail;
import com.yanxi.mapper.SlotDetailMapper;
import com.yanxi.service.ISlotDetailService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 抢座座位表，与座位是一对一关系 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2022-01-04
 */
@Service
public class SlotDetailServiceImpl extends ServiceImpl<SlotDetailMapper, SlotDetail> implements ISlotDetailService {

}
