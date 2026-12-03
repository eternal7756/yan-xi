package com.yanxi.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yanxi.dto.Result;
import com.yanxi.dto.ScrollResult;
import com.yanxi.dto.UserDTO;
import com.yanxi.entity.Moment;
import com.yanxi.entity.Follow;
import com.yanxi.entity.User;
import com.yanxi.entity.Outbox;
import com.yanxi.mapper.MomentMapper;
import com.yanxi.mapper.OutboxMapper;
import com.yanxi.service.IMomentService;
import com.yanxi.service.IFollowService;
import com.yanxi.service.IUserService;
import com.yanxi.utils.RedisConstants;
import com.yanxi.utils.SystemConstants;
import com.yanxi.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 动态服务实现（阶段 4）。
 * <p>
 * 点赞为什么用 ZSet 而不是直接 {@code UPDATE liked = liked + 1}：
 * <ol>
 *   <li>数据库方案无法判断「谁点的赞」，刷新页面会重复点赞</li>
 *   <li>ZSet 用 {@code blog:liked:{blogId}}（member = userId，score = 点赞时间戳）天然幂等，
 *       ZSCORE 判断是否存在即为「是否已点赞」，ZADD/ZREM 实现点赞与取消的切换</li>
 *   <li>score 带时间戳，ZREVRANGE 直接取 Top5 就是点赞排行榜，顺序天然正确</li>
 * </ol>
 *
 * @author 李石
 */
@Service
public class MomentServiceImpl extends ServiceImpl<MomentMapper, Moment> implements IMomentService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IUserService userService;

    @Resource
    private IFollowService followService;

    @Resource
    private OutboxMapper outboxMapper;

    @Transactional
    @Override
    public Result saveMoment(Moment blog) {
        UserDTO user = UserHolder.getUser();
        blog.setUserId(user.getId());
        // 长度兜底：DB 里 title 是 varchar(255)、content 是 varchar(2048)，
        // 超长会直接抛 SQL 异常变成 500。前端已加 maxlength，但接口可被直接调用，
        // 服务端必须再校验一次。
        if (blog.getTitle() != null && blog.getTitle().length() > 255) {
            return Result.fail("标题不能超过 255 个字");
        }
        if (blog.getContent() != null && blog.getContent().length() > 2048) {
            return Result.fail("正文不能超过 2048 个字");
        }
        // ① 落库（与下面的 outbox 写入在同一本地事务，要么都成、要么都回滚）
        boolean success = save(blog);
        if (!success) {
            return Result.fail("新增笔记失败");
        }
        // ② 写事务发件箱，替代原来在请求内同步推 Feed：
        //    - 原来同步推若 Redis 抖动会导致「动态入库却粉丝收件箱没收到」；
        //    - 现在交给 FeedPushWorker 异步、可重试地推送，保证不丢、不重复。
        long ts = System.currentTimeMillis();
        Outbox outbox = new Outbox()
                .setAggregateId(String.valueOf(blog.getId()))
                .setEventType("MOMENT_PUBLISHED")
                .setPayloadJson("{\"momentId\":" + blog.getId()
                        + ",\"authorId\":" + user.getId()
                        + ",\"ts\":" + ts + "}")
                .setStatus(Outbox.STATUS_PENDING)
                .setRetryCount(0);
        outboxMapper.insert(outbox);
        return Result.ok(blog.getId());
    }

    @Override
    public Result likeMoment(Long id) {
        Long userId = UserHolder.getUser().getId();
        String key = RedisConstants.BLOG_LIKED_KEY + id;
        // ZSCORE 判断当前用户是否已点赞（null = 未点赞）
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        if (score == null) {
            // 未点赞 → 点赞：先更新 DB 点赞数，成功再写 ZSet（保证两边一致）
            boolean success = update().setSql("liked = liked + 1").eq("id", id).update();
            if (success) {
                stringRedisTemplate.opsForZSet().add(key, userId.toString(), System.currentTimeMillis());
            }
        } else {
            // 已点赞 → 取消点赞
            boolean success = update().setSql("liked = liked - 1").eq("id", id).update();
            if (success) {
                stringRedisTemplate.opsForZSet().remove(key, userId.toString());
            }
        }
        return Result.ok();
    }

    @Override
    public Result queryHotMoment(Integer current) {
        Page<Moment> page = query().orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        List<Moment> records = page.getRecords();
        fillMomentInfo(records);
        return Result.ok(records);
    }

    /**
     * 我的学习动态：按发布时间倒序 —— 刚发的排最前。
     * <p>
     * 原实现写在 Controller 里且<b>没有 order by</b>，MySQL 会按主键升序返回，
     * 表现为「刚发的动态沉在最下面」。这里补上 orderByDesc("create_time")，
     * 同时补上 fillMomentInfo —— 原来没填充，昵称和头像都是空的。
     * <p>
     */
    @Override
    public Result queryMyMoment(Integer current) {
        UserDTO user = UserHolder.getUser();
        Page<Moment> page = query()
                .eq("user_id", user.getId())
                .orderByDesc("create_time")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        List<Moment> records = page.getRecords();
        fillMomentInfo(records);
        return Result.ok(records);
    }

    @Override
    public Result queryMomentById(Long id) {
        Moment blog = getById(id);
        if (blog == null) {
            return Result.fail("笔记不存在");
        }
        fillMomentInfo(Collections.singletonList(blog));
        return Result.ok(blog);
    }

    @Override
    public Result queryMomentLikes(Long id) {
        String key = RedisConstants.BLOG_LIKED_KEY + id;
        // ZREVRANGE 按 score(点赞时间) 倒序取前 5 名
        Set<String> top5 = stringRedisTemplate.opsForZSet().reverseRange(key, 0, 4);
        if (top5 == null || top5.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        List<Long> ids = top5.stream().map(Long::valueOf).collect(Collectors.toList());
        // 用 ORDER BY FIELD 保持 ZSet 取出的顺序（listByIds 会打乱顺序，排行榜就错了）
        String idStr = StrUtil.join(",", ids);
        List<User> users = userService.query()
                .in("id", ids)
                .last("ORDER BY FIELD(id," + idStr + ")")
                .list();
        List<UserDTO> dtos = users.stream()
                .map(u -> BeanUtil.copyProperties(u, UserDTO.class))
                .collect(Collectors.toList());
        return Result.ok(dtos);
    }

    @Override
    public Result queryMomentOfFollow(Long max, Integer offset) {
        Long userId = UserHolder.getUser().getId();
        // 首次请求不传 lastId 时，从当前时间开始往回拉
        if (max == null) {
            max = System.currentTimeMillis();
        }
        if (offset == null) {
            offset = 0;
        }
        String key = RedisConstants.FEED_KEY + userId;
        // 滚动分页：取 score <= max 的消息，跳过 offset 条，取 DEFAULT_PAGE_SIZE 条
        Set<ZSetOperations.TypedTuple<String>> tuples = stringRedisTemplate.opsForZSet()
                .reverseRangeByScoreWithScores(key, 0, max, offset, SystemConstants.DEFAULT_PAGE_SIZE);
        if (tuples == null || tuples.isEmpty()) {
            return Result.ok();
        }
        // 解析：收集 blogId，同时算出本次最小时间戳与它的偏移量
        List<Long> ids = new ArrayList<>(tuples.size());
        long minTime = 0;
        int os = 1;
        for (ZSetOperations.TypedTuple<String> tuple : tuples) {
            ids.add(Long.valueOf(tuple.getValue()));
            long time = tuple.getScore().longValue();
            if (time == minTime) {
                os++; // 同一毫秒内又一条，偏移量累加
            } else {
                minTime = time;
                os = 1;
            }
        }
        String idStr = StrUtil.join(",", ids);
        List<Moment> blogs = query().in("id", ids)
                .last("ORDER BY FIELD(id," + idStr + ")").list();
        fillMomentInfo(blogs);
        ScrollResult r = new ScrollResult();
        r.setList(blogs);
        r.setMinTime(minTime);
        r.setOffset(os);
        return Result.ok(r);
    }

    /**
     * 批量填充笔记的作者信息与「当前用户是否已点赞」。
     * <p>一次 SQL 查完所有作者，避免循环 getById 造成的 N+1 查询（原 MomentController 的问题）。
     */
    private void fillMomentInfo(List<Moment> blogs) {
        if (blogs == null || blogs.isEmpty()) {
            return;
        }
        Set<Long> userIds = blogs.stream().map(Moment::getUserId).collect(Collectors.toSet());
        Map<Long, User> userMap = userService.listByIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, u -> u));
        for (Moment blog : blogs) {
            User u = userMap.get(blog.getUserId());
            if (u != null) {
                blog.setName(u.getNickName());
                blog.setIcon(u.getIcon());
            }
            blog.setIsLike(isMomentLiked(blog.getId()));
        }
    }

    /**
     * 当前登录用户是否点赞过该笔记（ZSCORE 存在即为已点赞）。
     */
    private boolean isMomentLiked(Long blogId) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return false; // 未登录访问（如热门页匿名）不判断
        }
        String key = RedisConstants.BLOG_LIKED_KEY + blogId;
        Double score = stringRedisTemplate.opsForZSet().score(key, user.getId().toString());
        return score != null;
    }
}
