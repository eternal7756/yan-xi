package com.yanxi.utils;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 逻辑过期包装类：把业务数据与过期时间一起存入 Redis，
 * key 本身不设 TTL，靠 expireTime 做"逻辑过期"，用于解决热点 key 击穿。
 */
@Data
public class RedisData {
    /** 逻辑过期时间 */
    private LocalDateTime expireTime;
    /** 真实业务数据 */
    private Object data;
}
