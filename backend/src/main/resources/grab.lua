-- 抢座资格校验（Redis 单线程原子执行）
-- 只负责校验「有没有资格抢」：库存 + 一人一座，不生成订单号、不投递消息。
-- KEYS[1] = 库存 key      slot:stock:{slotId}
-- KEYS[2] = 一人一座 key  slot:order:{slotId}（Set，元素 = userId）
-- ARGV[1] = userId
-- 返回：0 = 放行（已扣 Redis 库存 + 记录一人一座）；1 = 库存不足；2 = 重复抢座

-- 库存 key 可能因预热未覆盖而缺失，统一按「库存不足」处理，避免 tonumber(nil) 比较报错
local stock = tonumber(redis.call('get', KEYS[1]))
if not stock or stock <= 0 then
    return 1
end

-- 一人一座：已抢过直接拒绝
if redis.call('sismember', KEYS[2], ARGV[1]) == 1 then
    return 2
end

-- 扣减 Redis 库存并记录一人一座（原子，中间不会被其他请求插入）
redis.call('incrby', KEYS[1], -1)
redis.call('sadd', KEYS[2], ARGV[1])
return 0
