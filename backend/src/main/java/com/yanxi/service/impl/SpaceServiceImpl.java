package com.yanxi.service.impl;

import com.yanxi.dto.Result;
import com.yanxi.dto.UserDTO;
import com.yanxi.entity.Space;
import com.yanxi.mapper.SpaceMapper;
import com.yanxi.service.ISpaceService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yanxi.utils.CacheClient;
import com.yanxi.utils.RedisConstants;
import com.yanxi.utils.SystemConstants;
import com.yanxi.utils.UserHolder;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class SpaceServiceImpl extends ServiceImpl<SpaceMapper, Space> implements ISpaceService {

    @Resource
    private CacheClient cacheClient;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryById(Long id) {
        // 默认走"缓存穿透"方案（缓存空值 + 短 TTL）。
        // 另外两种方案的切换示例（演示用）：
        //  Space space = cacheClient.queryWithMutex(
        //          RedisConstants.CACHE_SPACE_KEY, id, Space.class, this::getById,
        //          RedisConstants.CACHE_SPACE_TTL, TimeUnit.MINUTES);
        //  逻辑过期方案需先做数据预热（启动时或手动写入带逻辑过期的数据），再查：
        //  Space space = cacheClient.queryWithLogicalExpire(
        //          RedisConstants.CACHE_SPACE_KEY, id, Space.class, this::getById,
        //          RedisConstants.CACHE_SPACE_TTL, TimeUnit.MINUTES);
        Space space = cacheClient.queryWithPassThrough(
                RedisConstants.CACHE_SPACE_KEY, id, Space.class,
                this::getById, RedisConstants.CACHE_SPACE_TTL, TimeUnit.MINUTES);
        if (space == null) {
            return Result.fail("店铺不存在");
        }
        // 记录当日 UV：仅统计已登录用户（/space/** 是免登录接口，游客访问时 UserHolder 为空，跳过避免 NPE）
        UserDTO user = UserHolder.getUser();
        if (user != null) {
            String uvKey = RedisConstants.USER_UV_KEY + id + ":"
                    + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
            stringRedisTemplate.opsForHyperLogLog().add(uvKey, user.getId().toString());
        }
        return Result.ok(space);
    }

    @Override
    @Transactional
    public Result update(Space space) {
        Long id = space.getId();
        if (id == null) {
            return Result.fail("店铺id不能为空");
        }
        // Cache Aside 模式：先更新数据库，再删除缓存，避免读到脏数据
        updateById(space);
        stringRedisTemplate.delete(RedisConstants.CACHE_SPACE_KEY + id);
        return Result.ok();
    }

    @Override
    public Result querySpaceByLocation(Integer typeId, Double x, Double y, Integer current) {
        if (x == null || y == null) {
            return Result.fail("参数缺失");
        }
        // 经纬度合法性：Redis GEO 要求经度 [-180,180]、纬度约 [-85.05,85.05]，
        // 传越界值会让 GEORADIUS 直接抛错（表现为 500）。接口可被直接调用，
        // 不能只依赖前端定位一定是合法值。
        if (x < -180 || x > 180 || y < -85 || y > 85) {
            return Result.fail("经纬度不合法");
        }
        // typeId 为 null 或 0 表示「不限类型」。GEO 数据是按类型分桶存储的
        // （space:geo:{typeId}），所以「不限类型」只能逐桶查询后在内存里合并、统一排序分页。
        boolean allTypes = (typeId == null || typeId == 0);
        // 以 (x,y) 为中心、5km 为半径搜索附近空间（带距离，单位 m）。
        // 注意：原先误写成 5000 KILOMETERS（=5000 公里，近乎全国范围），导致「附近」名不副实。
        // 改为 5000 METERS = 5km，才是真正的「附近学习空间」。
        // 升级 spring-data-redis 至 2.7.18 后 GeoOperations.search() 已可用，
        // 改用 Redis 6.2+ 的 GEOSEARCH 命令（圆心+半径），语义与旧 GEORADIUS 完全一致。
        Distance radius = new Distance(5, Metrics.KILOMETERS);
        RedisGeoCommands.GeoSearchCommandArgs args = RedisGeoCommands.GeoSearchCommandArgs
                .newGeoSearchArgs().includeDistance().sortAscending();
        GeoReference<String> center = GeoReference.fromCoordinate(x, y);

        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> content = new ArrayList<>();
        if (allTypes) {
            // 生产环境建议改为维护一份「类型桶清单」（例如查 tb_space_type 取全部 typeId），
            // 避免 KEYS 扫描；这里类型数量固定且很少，用 KEYS 换取实现简洁。
            Set<String> keys = stringRedisTemplate.keys(RedisConstants.SPACE_GEO_KEY + "*");
            if (keys != null) {
                for (String k : keys) {
                    GeoResults<RedisGeoCommands.GeoLocation<String>> rs =
                            stringRedisTemplate.opsForGeo().search(k, center, radius, args);
                    if (rs != null && !rs.getContent().isEmpty()) {
                        content.addAll(rs.getContent());
                    }
                }
            }
        } else {
            GeoResults<RedisGeoCommands.GeoLocation<String>> rs = stringRedisTemplate.opsForGeo()
                    .search(RedisConstants.SPACE_GEO_KEY + typeId, center, radius, args);
            if (rs != null && !rs.getContent().isEmpty()) {
                content.addAll(rs.getContent());
            }
        }
        if (content.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        // GEOSEARCH 在 2.7 适配器下 sortAscending() 已可靠，这里仍保留内存按距离升序兜底，
        // 保证「最近优先」语义稳定。注意上面是把结果 addAll 进自建 ArrayList 才能直接排序；
        // 若直接拿 getContent() 则是不可变列表，直接 sort 会抛 UnsupportedOperationException。
        content.sort(Comparator.comparingDouble(
                r -> r.getDistance() == null ? Double.MAX_VALUE : r.getDistance().getValue()));
        int pageSize = SystemConstants.DEFAULT_PAGE_SIZE;
        int from = (current - 1) * pageSize;
        if (from >= content.size()) {
            return Result.ok(Collections.emptyList());
        }
        int to = Math.min(from + pageSize, content.size());
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> pageData = content.subList(from, to);

        // 收集 id 与对应距离
        List<Long> ids = new ArrayList<>(pageData.size());
        Map<Long, Double> distanceMap = new HashMap<>(pageData.size());
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> r : pageData) {
            Long id = Long.valueOf(r.getContent().getName());
            Double dist = r.getDistance() == null ? null : r.getDistance().getValue();
            ids.add(id);
            distanceMap.put(id, dist);
        }
        // 批量查 DB，拼出完整 Space（含 distance），再按 ids（已按距离升序）重排返回。
        // 注意：listByIds 返回的是 DB 主键顺序，必须手动按距离顺序重组，否则"最近优先"白做。
        List<Space> spaces = listByIds(ids);
        Map<Long, Space> spaceMap = new HashMap<>(spaces.size());
        for (Space s : spaces) {
            s.setDistance(distanceMap.get(s.getId()));
            spaceMap.put(s.getId(), s);
        }
        List<Space> ordered = new ArrayList<>(ids.size());
        for (Long id : ids) {
            Space s = spaceMap.get(id);
            if (s != null) {
                ordered.add(s);
            }
        }
        return Result.ok(ordered);
    }

    @Override
    public Result querySpaceUv(Long id) {
        if (id == null) {
            return Result.fail("参数缺失");
        }
        String uvKey = RedisConstants.USER_UV_KEY + id + ":"
                + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        Long uv = stringRedisTemplate.opsForHyperLogLog().size(uvKey);
        return Result.ok(uv);
    }
}
