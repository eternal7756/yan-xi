-- ============================================================================
-- 迁移脚本 02：为 tb_moment_comments 增加 (moment_id, create_time) 联合索引
--
-- 问题：MomentCommentsServiceImpl.queryByMomentId 的查询是
--   SELECT * FROM tb_moment_comments WHERE moment_id = ? ORDER BY create_time ASC
--   且 .list() 无分页；建表脚本除 PRIMARY 外没有任何索引，
--   EXPLAIN 显示 type=ALL（全表扫描）+ Using filesort，评论量一大接口线性变慢。
--
-- 为什么必须是联合索引而不是单列：
--   单列 idx(moment_id) 能把扫描行数降下来，但 ORDER BY create_time 仍要 filesort；
--   联合索引第二列在同一 moment_id 内本身有序，过滤与排序一次完成。
--   三方案 EXPLAIN 对照（2 万条）：
--     无索引            ALL   rows=20049  Using where; Using filesort
--     单列(moment_id)   ref   rows=200    Using index condition; Using filesort
--     联合(两列)        ref   rows=200    Using index condition（无 filesort）
--
-- 实测（10 万条评论，SELECT SQL_NO_CACHE ...，25 次取均值）：
--   优化前 avg 116.30ms / p95 146.38ms / rows 99648 / Using filesort
--   优化后 avg   1.75ms / p95   1.78ms / rows   200 / Using index condition
--   提速 66.4 倍，扫描行数减少 99.8%，filesort 消除。
--
-- 执行时机：请在 hmdp.sql 建表之后执行；已执行过的库重复运行会报
--   "Duplicate key name"，先 DROP 或跳过即可。
-- 回滚：ALTER TABLE `tb_moment_comments` DROP INDEX `idx_moment_create`;
-- ============================================================================

USE `hmdp`;

ALTER TABLE `tb_moment_comments`
    ADD INDEX `idx_moment_create` (`moment_id`, `create_time`);

-- 验证（应看到 type=ref、key=idx_moment_create、rows≈该动态的评论数、无 filesort）：
-- EXPLAIN SELECT * FROM tb_moment_comments
-- WHERE moment_id = 1 ORDER BY create_time ASC;
