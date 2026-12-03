package com.yanxi.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.yanxi.dto.LoginFormDTO;
import com.yanxi.dto.PasswordDTO;
import com.yanxi.dto.ResetPasswordDTO;
import com.yanxi.dto.Result;
import com.yanxi.dto.UserDTO;
import com.yanxi.entity.User;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IUserService extends IService<User> {

    /**
     * 发送手机验证码并存入 Redis
     *
     * @param phone 手机号
     */
    void sendCode(String phone);

    /**
     * 登录，返回可用于后续请求的 token。
     * <p>
     * 支持两种模式，由前端传入的参数决定：
     * <ul>
     *   <li>传 code —— 验证码登录</li>
     *   <li>传 password —— 密码登录</li>
     * </ul>
     *
     * @param loginForm 登录参数
     * @return token，前端需放入 authorization 请求头
     */
    String login(LoginFormDTO loginForm);

    /**
     * 登出：删除 Redis 中的登录凭证
     *
     * @param token 登录凭证
     */
    void logout(String token);

    /**
     * 设置或修改密码。
     * 用户此前没有密码时（验证码注册的用户）无需校验旧密码。
     *
     * @param dto 密码参数
     */
    void updatePassword(PasswordDTO dto);

    /**
     * 忘记密码：凭短信验证码重置密码
     *
     * @param dto 重置参数
     */
    void resetPassword(ResetPasswordDTO dto);

    /**
     * 签到：把当前登录用户「当月当天」的签到位标记为 1（基于 Redis Bitmap）。
     * key = {@code sign:{userId}:{yyyyMM}}，offset = 当月第几天 - 1。
     */
    Result sign();

    /**
     * 统计当前登录用户本月截至今天的连续签到天数。
     * 连续天数定义为：从今天往前数，连续的签到天数（今天未签也算 0）。
     */
    Result signCount();

    /**
     * 更新当前登录用户的资料（昵称 / 头像）。
     * 只更新传入的非空字段，未传的字段保持原值。
     */
    Result updateInfo(UserDTO dto);
}
