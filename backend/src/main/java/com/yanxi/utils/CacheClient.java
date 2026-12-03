package com.yanxi.utils;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * 通用缓存客户端：把"缓存穿透 / 缓存击穿 / 热点 key 逻辑过期"三种方案
 * 提炼成泛型 + 函数式接口的通用方法，供各业务模块复用。
 * 面试可以直接讲"我封装了一个 CacheClient"。
 */
@Component
public class CacheClient {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /** 逻辑过期重建用的独立线程池，避免阻塞 Tomcat 业务线程；线程设为守护线程，避免关闭时阻止 JVM 退出 */
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10,
            r -> {
                Thread t = new Thread(r, "cache-rebuild");
                t.setDaemon(true);
                return t;
            });

    /**
     * 将任意对象以 JSON 写入 Redis，并设置 TTL
     */
    public void set(String key, Object value, Long time, TimeUnit unit) {
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value), time, unit);
    }

    /**
     * 将对象包成 RedisData（带逻辑过期时间）写入 Redis，key 本身不设 TTL
     */
    public void setWithLogicalExpire(String key, Object value, Long time, TimeUnit unit) {
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(unit.toSeconds(time)));
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }

    /**
     * 方案1：缓存穿透 —— 缓存空值 + 短 TTL。
     * 适用：大多数普通查询。空值只缓存 CACHE_NULL_TTL 分钟，避免大量空 key 占内存。
     */
    public <R, ID> R queryWithPassThrough(String keyPrefix, ID id, Class<R> type,
                                          Function<ID, R> dbFallback, Long time, TimeUnit unit) {
        String key = keyPrefix + id;
        String json = stringRedisTemplate.opsForValue().get(key);
        // 命中非空值
        if (StrUtil.isNotBlank(json)) {
            return JSONUtil.toBean(json, type);
        }
        // 命中空值（缓存穿透防护）
        if (json != null) {
            return null;
        }
        // 未命中，查库
        R r = dbFallback.apply(id);
        if (r == null) {
            // 缓存空值，短 TTL
            stringRedisTemplate.opsForValue().set(key, "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
            return null;
        }
        // 写入缓存
        this.set(key, r, time, unit);
        return r;
    }

    /**
     * 方案2：缓存击穿 —— 互斥锁(setnx) + 双重检查。
     * 适用：热点 key 重建代价高，且允许短暂等待。
     */
    public <R, ID> R queryWithMutex(String keyPrefix, ID id, Class<R> type,
                                    Function<ID, R> dbFallback, Long time, TimeUnit unit) {
        String key = keyPrefix + id;
        String json = stringRedisTemplate.opsForValue().get(key);
        if (StrUtil.isNotBlank(json)) {
            return JSONUtil.toBean(json, type);
        }
        if (json != null) {
            return null;
        }
        // 获取互斥锁
        String lockKey = RedisConstants.LOCK_SPACE_KEY + id;
        R r = null;
        try {
            boolean isLock = tryLock(lockKey);
            if (!isLock) {
                // 未拿到锁，短暂休眠后重试
                Thread.sleep(50);
                return queryWithMutex(keyPrefix, id, type, dbFallback, time, unit);
            }
            // 双重检查：拿到锁后再看一次缓存，避免重复查库
            json = stringRedisTemplate.opsForValue().get(key);
            if (StrUtil.isNotBlank(json)) {
                return JSONUtil.toBean(json, type);
            }
            if (json != null) {
                return null;
            }
            r = dbFallback.apply(id);
            if (r == null) {
                stringRedisTemplate.opsForValue().set(key, "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
                return null;
            }
            this.set(key, r, time, unit);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            unlock(lockKey);
        }
        return r;
    }

    /**
     * 方案3：逻辑过期 —— 热点 key 永不过期，过期后异步重建。
     * 适用：极端热点 key（如爆款商品），要求零等待、可接受短暂返回旧数据。
     * 注意：使用此方案前必须先做数据预热（setWithLogicalExpire 写入带逻辑过期的数据）。
     */
    public <R, ID> R queryWithLogicalExpire(String keyPrefix, ID id, Class<R> type,
                                            Function<ID, R> dbFallback, Long time, TimeUnit unit) {
        String key = keyPrefix + id;
        String json = stringRedisTemplate.opsForValue().get(key);
        // 逻辑过期方案要求数据已预热：未命中直接返回空
        if (StrUtil.isBlank(json)) {
            return null;
        }
        RedisData redisData = JSONUtil.toBean(json, RedisData.class);
        R r = JSONUtil.toBean(JSONUtil.toJsonStr(redisData.getData()), type);
        LocalDateTime expireTime = redisData.getExpireTime();
        // 未过期，直接返回
        if (expireTime.isAfter(LocalDateTime.now())) {
            return r;
        }
        // 已逻辑过期，尝试获取锁，异步重建
        String lockKey = RedisConstants.LOCK_SPACE_KEY + id;
        boolean isLock = tryLock(lockKey);
        if (isLock) {
            CACHE_REBUILD_EXECUTOR.submit(() -> {
                try {
                    R newR = dbFallback.apply(id);
                    this.setWithLogicalExpire(key, newR, time, unit);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    unlock(lockKey);
                }
            });
        }
        // 返回旧数据（兜底）
        return r;
    }

    private boolean tryLock(String key) {
        Boolean flag = stringRedisTemplate.opsForValue()
                .setIfAbsent(key, "1", RedisConstants.LOCK_SPACE_TTL, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }

    private void unlock(String key) {
        stringRedisTemplate.delete(key);
    }

    /**
     * 优雅关闭钩子：显式关闭重建线程池。
     * 即便漏调，线程已被设为守护线程，也不会阻止 JVM 退出。
     */
    @PreDestroy
    public void destroy() {
        CACHE_REBUILD_EXECUTOR.shutdown();
    }
}
