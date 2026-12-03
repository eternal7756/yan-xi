package com.yanxi.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yanxi.dto.Result;
import com.yanxi.dto.UserDTO;
import com.yanxi.entity.Moment;
import com.yanxi.entity.Follow;
import com.yanxi.entity.User;
import com.yanxi.mapper.MomentMapper;
import com.yanxi.mapper.FollowMapper;
import com.yanxi.service.IFollowService;
import com.yanxi.service.IUserService;
import com.yanxi.utils.RedisConstants;
import com.yanxi.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 好友关注服务实现（阶段 5）。
 * <p>
 * 关注关系为什么用 Set（{@code follows:{userId}}，元素 = 关注的人的 id）而不是查数据库：
 * <ul>
 *   <li>SISMEMBER 判断「是否已关注」是 O(1)，不必每次查表</li>
 *   <li>SINTER 求两个用户的共同关注，一次命令完成，数据库要写 JOIN</li>
 *   <li>Set 天然去重，重复关注不会产生脏数据</li>
 * </ul>
 * 数据库 tb_follow 仍然保留（持久化 + 后续统计分析），Redis Set 作为读多写少的加速层。
 *
 * @author 李石
 */
@Service
public class FollowServiceImpl extends ServiceImpl<FollowMapper, Follow> implements IFollowService {

    /**
     * 关注时最多补推博主最近多少条历史笔记进收件箱。
     * 限制数量是防止关注一个发过几千条笔记的博主时，一次性写入过多数据拖慢接口。
     */
    private static final int FEED_BACKFILL_SIZE = 20;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IUserService userService;

    /**
     * 直接注入 Mapper 而不是 IMomentService：MomentServiceImpl 已经依赖了 IFollowService
     * （发笔记时要查粉丝列表），这里再注入 IMomentService 会形成循环依赖。
     */
    @Resource
    private MomentMapper blogMapper;

    @Override
    public Result follow(Long followUserId, Boolean isFollow) {
        Long userId = UserHolder.getUser().getId();
        String key = RedisConstants.FOLLOW_KEY + userId;
        String feedKey = RedisConstants.FEED_KEY + userId;
        if (isFollow) {
            // 关注：先落库，成功再写 Redis Set
            Follow follow = new Follow();
            follow.setUserId(userId);
            follow.setFollowUserId(followUserId);
            boolean success = save(follow);
            if (success) {
                stringRedisTemplate.opsForSet().add(key, followUserId.toString());
                // 关键：推模式（写扩散）只在「博主发笔记那一刻」推给当时的粉丝，
                // 所以关注之前博主发过的历史笔记不会进收件箱，主页会一片空白。
                // 这里在关注时把博主最近的笔记补推进来，关注后立刻就能看到内容。
                backfillFeed(feedKey, followUserId, FEED_BACKFILL_SIZE);
            }
        } else {
            // 取关：删库 + 删 Set + 清理收件箱
            boolean success = remove(new QueryWrapper<Follow>()
                    .eq("user_id", userId)
                    .eq("follow_user_id", followUserId));
            if (success) {
                stringRedisTemplate.opsForSet().remove(key, followUserId.toString());
                // 取关后不该再看到他的笔记，把补推进去的一并从收件箱移除
                removeFromFeed(feedKey, followUserId);
            }
        }
        return Result.ok();
    }

    /**
     * 把博主最近的笔记补推进收件箱。
     * score 用笔记的创建时间（而不是当前时间），保证时间线上的顺序和历史笔记一致。
     */
    private void backfillFeed(String feedKey, Long followUserId, int limit) {
        List<Moment> blogs = blogMapper.selectList(new QueryWrapper<Moment>()
                .eq("user_id", followUserId)
                .orderByDesc("create_time")
                .last("LIMIT " + limit));
        if (blogs == null || blogs.isEmpty()) {
            return;
        }
        for (Moment blog : blogs) {
            long score = (blog.getCreateTime() == null)
                    ? System.currentTimeMillis()
                    : blog.getCreateTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            stringRedisTemplate.opsForZSet().add(feedKey, blog.getId().toString(), score);
        }
    }

    /**
     * 取关：把该博主的笔记从收件箱移除。
     */
    private void removeFromFeed(String feedKey, Long followUserId) {
        List<Moment> blogs = blogMapper.selectList(new QueryWrapper<Moment>()
                .eq("user_id", followUserId)
                .select("id"));
        if (blogs == null || blogs.isEmpty()) {
            return;
        }
        Object[] ids = blogs.stream().map(b -> (Object) b.getId().toString()).toArray();
        stringRedisTemplate.opsForZSet().remove(feedKey, ids);
    }

    @Override
    public Result isFollow(Long followUserId) {
        Long userId = UserHolder.getUser().getId();
        String key = RedisConstants.FOLLOW_KEY + userId;
        Boolean member = stringRedisTemplate.opsForSet().isMember(key, followUserId.toString());
        return Result.ok(member != null && member);
    }

    @Override
    public Result followCommons(Long targetId) {
        Long userId = UserHolder.getUser().getId();
        String key1 = RedisConstants.FOLLOW_KEY + userId;
        String key2 = RedisConstants.FOLLOW_KEY + targetId;
        // SINTER：一次命令求出两个关注集合的交集
        Set<String> intersect = stringRedisTemplate.opsForSet().intersect(key1, key2);
        if (intersect == null || intersect.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        List<Long> ids = intersect.stream().map(Long::valueOf).collect(Collectors.toList());
        List<UserDTO> dtos = userService.listByIds(ids).stream()
                .map(u -> BeanUtil.copyProperties(u, UserDTO.class))
                .collect(Collectors.toList());
        return Result.ok(dtos);
    }
}
