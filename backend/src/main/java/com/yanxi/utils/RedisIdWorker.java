package com.yanxi.utils;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 基于 Redis 的全局唯一 ID 生成器。
 * <p>
 * 结构（共 64 bit）：符号位(1) + 时间戳(31) + 序列号(32)
 * <ul>
 *   <li>时间戳：相对 {@link #BEGIN_TIMESTAMP} 的秒数，31 bit 可支撑约 68 年</li>
 *   <li>序列号：Redis INCR 自增，按「业务前缀 + 日期」分 key，Redis 单日上限 2^32</li>
 * </ul>
 * 为什么要自己生成 ID：
 * <ol>
 *   <li>订单表 tb_booking 的主键是 {@code IdType.INPUT}，必须由程序生成</li>
 *   <li>用数据库自增 ID 会暴露业务量（爬 id 就能算出一天多少单）</li>
 *   <li>分库分表时自增 ID 不可用</li>
 * </ol>
 *
 * @author 李石
 */
@Component
public class RedisIdWorker {

    /**
     * 起始时间戳：2023-01-01 00:00:00 UTC
     */
    private static final long BEGIN_TIMESTAMP = 1672531200L;

    /**
     * 序列号占用的位数
     */
    private static final int COUNT_BITS = 32;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 生成全局唯一 ID
     *
     * @param keyPrefix 业务前缀，例如 order、blog
     * @return 全局唯一且趋势递增的 ID
     */
    public long nextId(String keyPrefix) {
        // 1. 生成时间戳（相对起始时间的秒数）
        LocalDateTime now = LocalDateTime.now();
        long nowSecond = now.toEpochSecond(ZoneOffset.UTC);
        long timestamp = nowSecond - BEGIN_TIMESTAMP;

        // 2. 生成序列号：按天计数，key 形如 icr:order:2026:10:06
        //    按天分片既能避免 key 无限膨胀，也便于按日期统计业务量
        String date = now.format(DateTimeFormatter.ofPattern("yyyy:MM:dd"));
        String key = "icr:" + keyPrefix + ":" + date;
        long count = stringRedisTemplate.opsForValue().increment(key);

        // 3. 拼接：时间戳左移后与序列号做或运算。
        //    注意这里不能用 + ，必须用位运算避免进位污染高位
        return timestamp << COUNT_BITS | count;
    }

    /**
     * 提取某个 ID 中的时间戳部分，便于反查生成时间。
     */
    public LocalDateTime parseTimestamp(long id) {
        long timestamp = id >>> COUNT_BITS;
        return LocalDateTime.ofEpochSecond(timestamp + BEGIN_TIMESTAMP, 0, ZoneOffset.UTC);
    }
}
