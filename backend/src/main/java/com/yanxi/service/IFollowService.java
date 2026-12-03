package com.yanxi.service;

import com.yanxi.dto.Result;
import com.yanxi.entity.Follow;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 好友关注服务类（关注关系用 Redis Set 存储）
 * </p>
 *
 * @author 虎哥
 * @since 2022-01-04
 */
public interface IFollowService extends IService<Follow> {

    /**
     * 关注 / 取关。
     *
     * @param followUserId 目标用户 id
     * @param isFollow     true 关注，false 取关
     */
    Result follow(Long followUserId, Boolean isFollow);

    /**
     * 当前登录用户是否关注了目标用户。
     */
    Result isFollow(Long followUserId);

    /**
     * 当前用户与目标用户的共同关注列表（SINTER 求交集）。
     */
    Result followCommons(Long targetId);
}
