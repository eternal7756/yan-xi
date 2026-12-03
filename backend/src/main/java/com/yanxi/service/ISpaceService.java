package com.yanxi.service;

import com.yanxi.dto.Result;
import com.yanxi.entity.Space;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface ISpaceService extends IService<Space> {
    /**
     * 根据 id 查询空间（走缓存）
     */
    Result queryById(Long id);

    /**
     * 更新空间（先更 DB 再删缓存，Cache Aside）
     */
    Result update(Space space);

    /**
     * 根据空间类型 + 当前经纬度查询附近商户（Redis GEO，半径 5km，按距离升序分页）
     */
    Result querySpaceByLocation(Integer typeId, Double x, Double y, Integer current);

    /**
     * 查询某商户当日 UV（HyperLogLog 去重后的独立访客数）
     */
    Result querySpaceUv(Long id);
}
