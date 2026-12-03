package com.yanxi.service.impl;

import com.yanxi.entity.UserInfo;
import com.yanxi.mapper.UserInfoMapper;
import com.yanxi.service.IUserInfoService;
import com.yanxi.utils.UserHolder;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-24
 */
@Service
public class UserInfoServiceImpl extends ServiceImpl<UserInfoMapper, UserInfo> implements IUserInfoService {

    /**
     * 新增或更新「当前登录用户」的详细资料。
     * <p>
     * 前端原本只有查询，这里补齐写入能力，让「编辑资料」能真正落到云端：
     * <ul>
     *   <li>首次编辑：插入一条，计数类字段给默认值，避免 null</li>
     *   <li>已存在：只更新用户可编辑的三个字段 —— 粉丝数、关注数、积分由业务逻辑维护，
     *       不允许前端传参覆盖（否则会出现「改个昵称把粉丝数清零」的问题）</li>
     * </ul>
     */
    @Override
    @Transactional
    public void updateMyInfo(UserInfo info) {
        Long userId = UserHolder.getUser().getId();
        // 长度兜底：city 是 varchar(64)、introduce 是 varchar(128)，超长会抛 SQL 异常。
        // 抛 IllegalArgumentException，由 Controller 转成 Result.fail（不暴露成 500）。
        if (info.getCity() != null && info.getCity().length() > 64) {
            throw new IllegalArgumentException("城市名称过长");
        }
        if (info.getIntroduce() != null && info.getIntroduce().length() > 128) {
            throw new IllegalArgumentException("个人介绍不能超过 128 个字");
        }
        info.setUserId(userId);
        // 时间由数据库维护，避免前端传入脏值
        info.setCreateTime(null);
        info.setUpdateTime(null);

        UserInfo exist = getById(userId);
        if (exist == null) {
            if (info.getFans() == null) {
                info.setFans(0);
            }
            if (info.getFollowee() == null) {
                info.setFollowee(0);
            }
            if (info.getCredits() == null) {
                info.setCredits(0);
            }
            if (info.getLevel() == null) {
                info.setLevel(false);
            }
            save(info);
            return;
        }
        lambdaUpdate()
                .eq(UserInfo::getUserId, userId)
                .set(info.getCity() != null, UserInfo::getCity, info.getCity())
                .set(info.getIntroduce() != null, UserInfo::getIntroduce, info.getIntroduce())
                .set(info.getGender() != null, UserInfo::getGender, info.getGender())
                .update();
    }
}
