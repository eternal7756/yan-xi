-- 超时关单的 Redis 回滚（Redis 单线程原子执行）
-- 与 grab.lua 职责严格分离：grab.lua 只负责"校验抢座资格"，
-- 本脚本只负责"取消时的反向操作"，两者互不干涉。
--
-- KEYS[1] = 库存 key      slot:stock:{slotId}
-- KEYS[2] = 一人一座 key  slot:order:{slotId}（Set，元素 = userId）
-- ARGV[1] = userId
-- ARGV[2] = 本次要回滚的座位数（通常 1）
-- 返回：1 = 回滚完成

-- 库存加回（INCR 负数 = 减；这里用正数 = 加回）
redis.call('incrby', KEYS[1], ARGV[2])

-- 移除一人一座标记：这样用户取消后还能重新抢该时段
redis.call('srem', KEYS[2], ARGV[1])

return 1
