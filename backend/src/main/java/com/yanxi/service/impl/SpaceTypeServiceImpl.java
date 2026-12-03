package com.yanxi.service.impl;

import cn.hutool.json.JSONUtil;
import com.yanxi.dto.Result;
import com.yanxi.entity.SpaceType;
import com.yanxi.mapper.SpaceTypeMapper;
import com.yanxi.service.ISpaceTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yanxi.utils.RedisConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class SpaceTypeServiceImpl extends ServiceImpl<SpaceTypeMapper, SpaceType> implements ISpaceTypeService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryTypeList() {
        String key = RedisConstants.CACHE_SPACE_TYPE_KEY;
        // 1. 从 Redis List 读
        List<String> list = stringRedisTemplate.opsForList().range(key, 0, -1);
        if (list != null && !list.isEmpty()) {
            List<SpaceType> typeList = list.stream()
                    .map(s -> JSONUtil.toBean(s, SpaceType.class))
                    .collect(Collectors.toList());
            return Result.ok(typeList);
        }
        // 2. 未命中，查库
        List<SpaceType> typeList = query().orderByAsc("sort").list();
        // 3. 写入 Redis（List 结构保护热点 key：不能删除，只能过期后重建）
        if (typeList != null && !typeList.isEmpty()) {
            List<String> jsonList = typeList.stream()
                    .map(JSONUtil::toJsonStr)
                    .collect(Collectors.toList());
            stringRedisTemplate.opsForList().rightPushAll(key, jsonList);
            stringRedisTemplate.expire(key, RedisConstants.CACHE_SPACE_TTL, TimeUnit.MINUTES);
        }
        return Result.ok(typeList);
    }
}
