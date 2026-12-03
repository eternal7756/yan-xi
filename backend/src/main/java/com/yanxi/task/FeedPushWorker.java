package com.yanxi.task;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yanxi.entity.Follow;
import com.yanxi.entity.Outbox;
import com.yanxi.mapper.OutboxMapper;
import com.yanxi.service.IFollowService;
import com.yanxi.utils.RedisConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Feed 推送 worker：把 tb_outbox 里待发送的动态发布事件，
 * 异步推送给作者的所有粉丝（写扩散到各自的收件箱 ZSet moment:feed:{fanId}）。
 *
 * 相比在 saveMoment 里同步推，这里：
 *  - 失败可重试（status 留在 PENDING，下一轮继续扫），不会丢；
 *  - Redis 抖动不会导致「动态已入库却粉丝收件箱没收到」；
 *  - 主接口不再因推送阻塞，返回更快。
 */
@Slf4j
@Component
public class FeedPushWorker {

    @Resource
    private OutboxMapper outboxMapper;
    @Resource
    private IFollowService followService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private static final int MAX_RETRY = 5;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** 每 5 秒扫一批待发送记录，fixedDelay 保证上一轮跑完才开启下一轮 */
    @Scheduled(fixedDelay = 5000)
    @Transactional
    public void pushPendingFeeds() {
        List<Outbox> pending = outboxMapper.selectList(
                new QueryWrapper<Outbox>()
                        .eq("status", Outbox.STATUS_PENDING)
                        .orderByAsc("create_time")
                        .last("LIMIT 100"));
        if (pending.isEmpty()) {
            return;
        }
        for (Outbox outbox : pending) {
            try {
                pushOne(outbox);
                outbox.setStatus(Outbox.STATUS_SENT);
                outbox.setSentTime(LocalDateTime.now());
            } catch (Exception e) {
                log.error("推 Feed 失败, outboxId={}", outbox.getId(), e);
                int retry = outbox.getRetryCount() + 1;
                outbox.setRetryCount(retry);
                if (retry >= MAX_RETRY) {
                    outbox.setStatus(Outbox.STATUS_FAILED);
                    log.warn("推 Feed 放弃重试, outboxId={}", outbox.getId());
                }
            }
            outboxMapper.updateById(outbox);
        }
    }

    private void pushOne(Outbox outbox) throws Exception {
        Map<String, Long> payload = OBJECT_MAPPER.readValue(
                outbox.getPayloadJson(), new TypeReference<Map<String, Long>>() {});
        Long momentId = payload.get("momentId");
        Long authorId = payload.get("authorId");
        Long ts = payload.get("ts");
        double score = (ts != null) ? ts.doubleValue() : System.currentTimeMillis();

        List<Follow> fans = followService.query().eq("follow_user_id", authorId).list();
        for (Follow fan : fans) {
            stringRedisTemplate.opsForZSet().add(
                    RedisConstants.FEED_KEY + fan.getUserId(),
                    momentId.toString(),
                    score);
        }
    }
}
