-- ============================================================================
-- 迁移脚本 03：抢座时段补充「可预约时段」字段（抢座 -> 抢座语义）
--
-- 语义：一张 type=1 的时段 = 一个可预约时段（座位库存即抢座库存）。
--   title / sub_title  展示为时段名称（如「周六下午场 · 静音舱」）
--   stock              该时段剩余座位（复用原抢座库存，Redis 预扣逻辑不变）
--   begin_time/end_time 抢购窗口（何时开放抢座，含时段校验）
--   slot_date/start/end 座位的实际使用时段（新增，本次补的真实字段）
--
-- 设计取舍：不新建 slot 表、不改 slot_id 字段名、不动 grab.lua / Stream，
-- 只在抢座时段上补时段字段，让业务语义从「抢座」变成「抢座」，同时零回归。
--
-- 执行时机：在 hmdp.sql + migration_01 + migration_02 之后执行。
-- 回滚：ALTER TABLE tb_slot_detail DROP COLUMN slot_date, DROP COLUMN slot_start, DROP COLUMN slot_end;
-- ============================================================================

USE `hmdp`;

ALTER TABLE `tb_slot_detail`
    ADD COLUMN `slot_date`  DATE NULL COMMENT '可预约日期' AFTER `end_time`,
    ADD COLUMN `slot_start` TIME NULL COMMENT '可预约时段开始' AFTER `slot_date`,
    ADD COLUMN `slot_end`   TIME NULL COMMENT '可预约时段结束' AFTER `slot_start`;

-- 演示数据：把测试抢座时段改成一个可预约时段
UPDATE `tb_slot` SET `title` = '周六下午场 · 静音舱', `sub_title` = '14:00-16:00 可预约' WHERE `id` = 2;
UPDATE `tb_slot_detail` SET `slot_date` = '2026-11-21', `slot_start` = '14:00:00', `slot_end` = '16:00:00' WHERE `slot_id` = 2;
