package com.yanxi.controller;


import com.yanxi.dto.LoginFormDTO;
import com.yanxi.dto.PasswordDTO;
import com.yanxi.dto.Result;
import com.yanxi.dto.ResetPasswordDTO;
import com.yanxi.dto.UserDTO;
import com.yanxi.entity.UserInfo;
import com.yanxi.service.IUserInfoService;
import com.yanxi.service.IUserService;
import com.yanxi.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import javax.validation.Valid;

/**
 * <p>
 * 前端控制器
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Slf4j
@RestController
@RequestMapping("/user")
public class UserController {

    @Resource
    private IUserService userService;

    @Resource
    private IUserInfoService userInfoService;

    /**
     * 发送手机验证码
     */
    @PostMapping("code")
    public Result sendCode(@RequestParam("phone") String phone) {
        userService.sendCode(phone);
        return Result.ok();
    }

    /**
     * 登录功能
     * <p>
     * 返回 token 字符串本身（而非包装成对象），这与前端请求封装中
     * {@code sessionStorage.setItem("token", data)} 的约定保持一致。
     *
     * @param loginForm 登录参数，包含手机号、验证码；或者手机号、密码
     */
    @PostMapping("/login")
    public Result login(@RequestBody LoginFormDTO loginForm) {
        String token = userService.login(loginForm);
        return Result.ok(token);
    }

    /**
     * 登出功能：删除 Redis 中的登录凭证
     */
    @PostMapping("/logout")
    public Result logout(@RequestHeader(value = "authorization", required = false) String token) {
        userService.logout(token);
        return Result.ok();
    }

    /**
     * 获取当前登录用户。
     * 该路径需要登录，LoginInterceptor 会在未登录时返回 401，
     * 因此这里拿到的 UserHolder 必定有值。
     */
    @GetMapping("/me")
    public Result me() {
        UserDTO user = UserHolder.getUser();
        return Result.ok(user);
    }

    /**
     * 到店学习打卡（需登录）：把当月当天这位用户的打卡位标记为 1。
     */
    @PostMapping("/checkin")
    public Result checkin() {
        return userService.sign();
    }

    /**
     * 统计当月连续打卡天数（需登录）。
     */
    @GetMapping("/checkin/count")
    public Result checkinCount() {
        return userService.signCount();
    }

    /**
     * 设置或修改密码（需登录）。
     * <p>
     * 验证码注册的用户并没有密码，首次调用时可以不传 oldPassword。
     */
    @PostMapping("/password")
    public Result updatePassword(@Valid @RequestBody PasswordDTO dto) {
        userService.updatePassword(dto);
        return Result.ok();
    }

    /**
     * 忘记密码：凭短信验证码重置（无需登录）
     */
    @PostMapping("/password/reset")
    public Result resetPassword(@Valid @RequestBody ResetPasswordDTO dto) {
        userService.resetPassword(dto);
        return Result.ok();
    }

    /**
     * 更新当前登录用户的资料（昵称 / 头像），需登录。
     * <p>
     * 只更新前端传来的非空字段（MyBatis-Plus 默认忽略 null 字段），
     * 因此改昵称不会把头像清空。
     */
    @PutMapping("/info")
    public Result updateInfo(@RequestBody UserDTO dto) {
        return userService.updateInfo(dto);
    }

    /**
     * 更新当前登录用户的详细资料（城市 / 个人介绍 / 性别），需登录。
     * 与上面的 {@code PUT /user/info} 分开：两者落的是不同的表
     * （tb_user 存昵称头像，tb_user_info 存详细资料）。
     */
    @PutMapping("/info/detail")
    public Result updateInfoDetail(@RequestBody UserInfo info) {
        try {
            userInfoService.updateMyInfo(info);
        } catch (IllegalArgumentException e) {
            // 参数类错误转成友好提示，不要暴露成 500
            return Result.fail(e.getMessage());
        }
        return Result.ok();
    }

    @GetMapping("/info/{id}")
    public Result info(@PathVariable("id") Long userId){
        // 查询详情
        UserInfo info = userInfoService.getById(userId);
        if (info == null) {
            // 没有详情，应该是第一次查看详情
            return Result.ok();
        }
        info.setCreateTime(null);
        info.setUpdateTime(null);
        // 返回
        return Result.ok(info);
    }
}
