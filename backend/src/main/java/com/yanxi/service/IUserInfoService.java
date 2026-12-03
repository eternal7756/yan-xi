package com.yanxi.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.yanxi.entity.UserInfo;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-24
 */
public interface IUserInfoService extends IService<UserInfo> {

    /**
     * 新增或更新当前登录用户的详细资料（城市 / 个人介绍 / 性别）。
     * 首次编辑时插入一条；已存在则只更新这三个字段。
     */
    void updateMyInfo(UserInfo info);
}
