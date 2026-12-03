package com.yanxi.service;

import com.yanxi.dto.Result;
import com.yanxi.entity.Moment;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IMomentService extends IService<Moment> {

    /**
     * 发布动态，并推送到粉丝收件箱。
     */
    Result saveMoment(Moment blog);

    /**
     * 查询热门笔记（按点赞数倒序）。
     */
    Result queryHotMoment(Integer current);

    /**
     * 查询「我的」学习动态（按发布时间倒序，刚发的排最前），含作者信息与点赞状态。
     */
    Result queryMyMoment(Integer current);

    /**
     * 查询笔记详情（含作者信息与当前用户点赞状态）。
     */
    Result queryMomentById(Long id);

    /**
     * 点赞 / 取消点赞（幂等切换），基于 ZSet 实现。
     */
    Result likeMoment(Long id);

    /**
     * 查询笔记的点赞排行榜 Top5（按点赞时间倒序）。
     */
    Result queryMomentLikes(Long id);

    /**
     * 查询关注的人发布的笔记（Feed 流，滚动分页）。
     *
     * @param max    上次拉取到的最小时间戳，首次可为 null（取当前时间）
     * @param offset 在 max 时间戳上的偏移量
     */
    Result queryMomentOfFollow(Long max, Integer offset);
}
