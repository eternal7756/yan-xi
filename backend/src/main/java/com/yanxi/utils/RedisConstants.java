package com.yanxi.utils;

public class RedisConstants {
    public static final String LOGIN_CODE_KEY = "login:code:";
    /** 验证码有效期，单位：分钟 */
    public static final Long LOGIN_CODE_TTL = 5L;
    public static final String LOGIN_USER_KEY = "login:token:";
    /**
     * 登录后 token 的有效期，单位：分钟。
     * 原值是 36000（约 25 天），等同于永久不过期，失去了自动登出的意义；
     * 改成 30 分钟后，配合 RefreshTokenInterceptor 每次请求续期，
     * 语义就是「连续 30 分钟无操作才需要重新登录」。
     */
    public static final Long LOGIN_USER_TTL = 30L;

    /**
     * 密码连续输错次数的 key 前缀，后接手机号
     */
    public static final String LOGIN_PWD_ERROR_KEY = "login:pwd:error:";
    /** 密码最大连续错误次数 */
    public static final Integer LOGIN_PWD_MAX_ERROR = 5;
    /** 锁定时间，单位：分钟 */
    public static final Long LOGIN_PWD_LOCK_TTL = 10L;

    public static final Long CACHE_NULL_TTL = 2L;

    public static final Long CACHE_SPACE_TTL = 30L;
    public static final String CACHE_SPACE_KEY = "cache:space:";

    public static final String CACHE_SPACE_TYPE_KEY = "cache:spaceType:list";

    public static final String LOCK_SPACE_KEY = "lock:space:";
    public static final Long LOCK_SPACE_TTL = 10L;

    public static final String SLOT_STOCK_KEY = "slot:stock:";
    /**
     * 一人一座标记：{@code slot:order:{slotId}} 是一个 Set，元素为 userId。
     * 在 Redis 单线程下用 SISMEMBER/SADD 天然原子，配合 Lua 脚本做「一人一座」的快速拦截。
     */
    public static final String SLOT_ORDER_KEY = "slot:order:";
    /**
     * 预约异步下单消息队列（Redis Stream）。
     * 主线程预校验通过后只投递一条消息，真正的建单 + 扣座位由后台消费线程异步完成，
     * 把耗时的 DB 操作从请求链路剥离，QPS 提升一个数量级。
     */
    public static final String STREAM_ORDERS_KEY = "stream:bookings";
    public static final String BLOG_LIKED_KEY = "moment:liked:";
    public static final String FEED_KEY = "moment:feed:";
    /**
     * 关注关系：{@code follows:{userId}} 是一个 Set，元素为「该用户关注的人」的 userId。
     * 用 Set 而非数据库查询的好处：SISMEMBER 判断关注状态、SINTER 求共同关注都是 O(1)/O(N) 的内存操作。
     */
    public static final String FOLLOW_KEY = "follows:";
    public static final String SPACE_GEO_KEY = "space:geo:";
    public static final String USER_SIGN_KEY = "checkin:";

    /**
     * 学习空间详情页热度统计（HyperLogLog）。
     * 实际 key 形如 {@code hot:space:{spaceId}:{yyyyMMdd}}，按天分桶，便于统计当日独立访客数。
     */
    public static final String USER_UV_KEY = "hot:space:";
}
