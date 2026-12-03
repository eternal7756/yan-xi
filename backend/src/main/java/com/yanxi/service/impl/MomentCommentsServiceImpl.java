package com.yanxi.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.yanxi.dto.CommentVO;
import com.yanxi.entity.MomentComments;
import com.yanxi.entity.User;
import com.yanxi.mapper.MomentCommentsMapper;
import com.yanxi.service.IMomentCommentsService;
import com.yanxi.service.IMomentService;
import com.yanxi.service.IUserService;
import com.yanxi.utils.UserHolder;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 学习动态评论服务实现。
 * <p>
 * 表、实体、Mapper 建好后，补齐业务方法：
 * <ul>
 *   <li>评论列表：按动态 id 查，并批量回填评论者的头像与昵称（批量查，避免 N+1）</li>
 *   <li>发表评论：落库后把动态的评论数 +1（用 SQL 自增，避免读-改-写的并发覆盖）</li>
 * </ul>
 *
 * @author 李石
 */
@Service
public class MomentCommentsServiceImpl extends ServiceImpl<MomentCommentsMapper, MomentComments> implements IMomentCommentsService {

    @Resource
    private IUserService userService;

    @Resource
    private IMomentService blogService;

    @Override
    public List<CommentVO> queryByMomentId(Long blogId) {
        if (blogId == null) {
            return Collections.emptyList();
        }
        List<MomentComments> list = lambdaQuery()
                .eq(MomentComments::getMomentId, blogId)
                .orderByAsc(MomentComments::getCreateTime)
                .list();
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        // 批量查评论者信息，避免逐条查库造成 N+1
        List<Long> userIds = new ArrayList<>(list.size());
        for (MomentComments c : list) {
            userIds.add(c.getUserId());
        }
        List<User> users = userService.listByIds(userIds);
        Map<Long, User> userMap = new HashMap<>(userIds.size());
        if (users != null) {
            for (User u : users) {
                userMap.put(u.getId(), u);
            }
        }
        List<CommentVO> vos = new ArrayList<>(list.size());
        for (MomentComments c : list) {
            CommentVO vo = new CommentVO();
            BeanUtil.copyProperties(c, vo);
            User u = userMap.get(c.getUserId());
            if (u != null) {
                vo.setIcon(u.getIcon());
                vo.setName(u.getNickName());
            }
            vos.add(vo);
        }
        return vos;
    }

    @Override
    public void addComment(Long blogId, String content) {
        if (blogId == null || content == null || content.trim().isEmpty()) {
            throw new IllegalArgumentException("评论内容不能为空");
        }
        // 长度兜底：tb_moment_comments.content 是 varchar(255)，超长会抛 SQL 异常变成 500。
        // Controller 会把 IllegalArgumentException 转成 Result.fail，不会暴露成 500。
        if (content.trim().length() > 255) {
            throw new IllegalArgumentException("评论不能超过 255 个字");
        }
        // 评论的动态必须存在，避免给不存在的 blogId 挂评论（脏数据 + 计数错乱）
        if (blogService.getById(blogId) == null) {
            throw new IllegalArgumentException("该动态不存在");
        }
        Long userId = UserHolder.getUser().getId();
        MomentComments comment = new MomentComments();
        comment.setUserId(userId);
        comment.setMomentId(blogId);
        comment.setContent(content.trim());
        comment.setParentId(0L);   // 一级评论
        comment.setAnswerId(0L);
        comment.setLiked(0);
        comment.setStatus(false);  // 0：正常
        save(comment);
        // 动态评论数 +1：用 SQL 自增而不是「先读再写」，避免并发下互相覆盖
        blogService.update().setSql("comments = comments + 1").eq("id", blogId).update();
    }
}
