package com.yanxi;

import com.yanxi.entity.Space;
import com.yanxi.service.ISpaceService;
import com.yanxi.utils.RedisConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 启动时自动把「已上架空间」的经纬度预热进 Redis GEO。
 * <p>
 * 按 {@code typeId} 分桶写入 {@code space:geo:{typeId}}，value 为空间 id，
 * 这样「附近商户」查询只需 GEOSEARCH 对应类型的一个 key，避免全量扫描。
 * 每次启动先 {@code delete} 旧 key 再 {@code add}，天然幂等、不怕脏数据累积。
 *
 * @author 李石
 */
@Component
public class SpaceGeoLoader implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SpaceGeoLoader.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private ISpaceService spaceService;

    @Override
    public void run(String... args) {
        List<Space> spaces = spaceService.list();
        if (spaces == null || spaces.isEmpty()) {
            log.warn("[GEO预热] 未查询到任何空间，跳过");
            return;
        }

        // 按 typeId 分组，丢弃没有经纬度的脏数据
        Map<Long, List<Space>> byType = new HashMap<>();
        for (Space space : spaces) {
            if (space.getX() == null || space.getY() == null) {
                continue;
            }
            List<Space> list = byType.get(space.getTypeId());
            if (list == null) {
                list = new ArrayList<>();
                byType.put(space.getTypeId(), list);
            }
            list.add(space);
        }

        int total = 0;
        for (Map.Entry<Long, List<Space>> entry : byType.entrySet()) {
            String key = RedisConstants.SPACE_GEO_KEY + entry.getKey();
            // 先清后写，保证幂等
            stringRedisTemplate.delete(key);
            List<RedisGeoCommands.GeoLocation<String>> locations = new ArrayList<>(entry.getValue().size());
            for (Space space : entry.getValue()) {
                locations.add(new RedisGeoCommands.GeoLocation<>(
                        String.valueOf(space.getId()),
                        new Point(space.getX(), space.getY())));
            }
            if (!locations.isEmpty()) {
                stringRedisTemplate.opsForGeo().add(key, locations);
                total += locations.size();
            }
        }
        log.info("[GEO预热] 完成：{} 种空间类型，共 {} 个空间写入 Redis GEO", byType.size(), total);
    }
}
