package com.yanxi.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.yanxi.dto.CommentVO;
import com.yanxi.entity.MomentComments;

import java.util.List;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IMomentCommentsService extends IService<MomentComments> {

    /**
     * 查询某条学习动态的评论列表（按时间升序），已回填评论者头像与昵称。
     */
    List<CommentVO> queryByMomentId(Long blogId);

    /**
     * 发表评论（当前登录用户），落库后动态评论数 +1。
     */
    void addComment(Long blogId, String content);
}
