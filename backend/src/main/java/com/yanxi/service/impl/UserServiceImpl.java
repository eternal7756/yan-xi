package com.yanxi.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yanxi.dto.LoginFormDTO;
import com.yanxi.dto.PasswordDTO;
import com.yanxi.dto.ResetPasswordDTO;
import com.yanxi.dto.Result;
import com.yanxi.dto.UserDTO;
import com.yanxi.entity.User;
import com.yanxi.exception.BizException;
import com.yanxi.mapper.UserMapper;
import com.yanxi.service.IUserService;
import com.yanxi.utils.PasswordUtil;
import com.yanxi.utils.RegexUtils;
import com.yanxi.utils.RedisConstants;
import com.yanxi.utils.SystemConstants;
import com.yanxi.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 *  服务实现类
 * </p>
 * <p>
 * 登录本质：校验通过后放弃 HttpSession，把脱敏用户信息存入 Redis Hash，
 * 再把随机 token 发给前端。后续请求由拦截器拿 token 去 Redis 换身份，
 * 从而天然支持集群部署，也不再依赖单机的 Session copy。
 *
 * @author 李石
 */
@Slf4j
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public void sendCode(String phone) {
        // 1. 校验手机号
        if (RegexUtils.isPhoneInvalid(phone)) {
            throw new BizException("手机号格式错误");
        }

        // 2. 发送频率限制：同一个号码 60 秒内只能发一次。
        //    没有这一步的话，接口会被用来刷短信（短信轰炸），既烧钱又骚扰用户。
        String limitKey = RedisConstants.LOGIN_CODE_KEY + "limit:" + phone;
        Boolean firstTime = stringRedisTemplate.opsForValue()
                .setIfAbsent(limitKey, "1", 60, TimeUnit.SECONDS);
        if (Boolean.FALSE.equals(firstTime)) {
            throw new BizException("验证码发送过于频繁，请稍后再试");
        }

        // 3. 生成 6 位验证码存入 Redis（真实场景这里调第三方短信平台，此处仅打日志）
        String code = RandomUtil.randomNumbers(6);
        stringRedisTemplate.opsForValue().set(
                RedisConstants.LOGIN_CODE_KEY + phone,
                code,
                RedisConstants.LOGIN_CODE_TTL,
                TimeUnit.MINUTES);

        log.debug("向手机号 {} 发送验证码 {}，有效期 {} 分钟", phone, code, RedisConstants.LOGIN_CODE_TTL);
    }

    @Override
    public String login(LoginFormDTO loginForm) {
        String phone = loginForm.getPhone();
        if (RegexUtils.isPhoneInvalid(phone)) {
            throw new BizException("手机号格式错误");
        }
        // 按入参自动区分登录方式：传了密码走密码登录，否则按验证码登录处理
        if (StrUtil.isNotBlank(loginForm.getPassword())) {
            return loginByPassword(loginForm);
        }
        return loginByCode(loginForm);
    }

    @Override
    public void logout(String token) {
        if (StrUtil.isBlank(token)) {
            return;
        }
        stringRedisTemplate.delete(RedisConstants.LOGIN_USER_KEY + token);
    }

    @Override
    public void updatePassword(PasswordDTO dto) {
        UserDTO current = UserHolder.getUser();
        if (current == null) {
            throw new BizException("请先登录");
        }
        User user = getById(current.getId());
        if (user == null) {
            throw new BizException("用户不存在");
        }

        String storedPassword = user.getPassword();
        boolean alreadyHasPassword = StrUtil.isNotBlank(storedPassword);

        // 已有密码时必须校验旧密码，避免会话被盗后被直接篡改
        if (alreadyHasPassword) {
            if (StrUtil.isBlank(dto.getOldPassword())) {
                throw new BizException("请输入原密码");
            }
            if (!PasswordUtil.matches(dto.getOldPassword(), storedPassword)) {
                throw new BizException("原密码错误");
            }
        }
        // 首次设置密码则不校验旧密码（验证码注册的用户本来就没有密码）

        String newEncoded = PasswordUtil.encode(dto.getNewPassword());
        lambdaUpdate()
                .eq(User::getId, current.getId())
                .set(User::getPassword, newEncoded)
                .update();
        log.debug("用户 {} 密码已更新为 BCrypt", user.getPhone());
    }

    @Override
    public void resetPassword(ResetPasswordDTO dto) {
        String phone = dto.getPhone();
        if (RegexUtils.isPhoneInvalid(phone)) {
            throw new BizException("手机号格式错误");
        }

        String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY + phone);
        if (cacheCode == null || !cacheCode.equals(dto.getCode())) {
            throw new BizException("验证码错误或已失效");
        }

        User user = query().eq("phone", phone).one();
        if (user == null) {
            throw new BizException("该手机号尚未注册");
        }

        // 验证码一次性消费
        stringRedisTemplate.delete(RedisConstants.LOGIN_CODE_KEY + phone);
        // 解锁：重置成功后清除此前的密码错误计数
        stringRedisTemplate.delete(RedisConstants.LOGIN_PWD_ERROR_KEY + phone);

        String newEncoded = PasswordUtil.encode(dto.getNewPassword());
        lambdaUpdate()
                .eq(User::getId, user.getId())
                .set(User::getPassword, newEncoded)
                .update();
        log.debug("用户 {} 已通过验证码重置密码", phone);
    }

    @Override
    public Result sign() {
        // 1. 当前登录用户（拦截器已保证非 null）
        Long userId = UserHolder.getUser().getId();
        // 2. 计算日期后缀 yyyyMM 与当月第几天（1-based）
        LocalDateTime now = LocalDateTime.now();
        String keySuffix = now.format(DateTimeFormatter.ofPattern("yyyyMM"));
        int dayOfMonth = now.getDayOfMonth();
        // 3. key = sign:{userId}:{yyyyMM}，offset 从 0 开始，第几天就减 1
        String key = RedisConstants.USER_SIGN_KEY + userId + ":" + keySuffix;
        stringRedisTemplate.opsForValue().setBit(key, dayOfMonth - 1, true);
        // 4. 把 key 的过期时间对齐到本月最后一刻（23:59:59），避免无限堆积
        stringRedisTemplate.expire(key, secondsToMonthEnd(now), TimeUnit.SECONDS);
        return Result.ok();
    }

    @Override
    public Result signCount() {
        // 1. 当前登录用户
        Long userId = UserHolder.getUser().getId();
        // 2. key 与当月当天
        LocalDateTime now = LocalDateTime.now();
        String keySuffix = now.format(DateTimeFormatter.ofPattern("yyyyMM"));
        int dayOfMonth = now.getDayOfMonth();
        String key = RedisConstants.USER_SIGN_KEY + userId + ":" + keySuffix;
        // 3. 从今天往回 GETBIT 每一位，遇到未签到的那天就中断，即为连续签到天数
        //    （替代 BITFIELD：逻辑更直观，无需理解位序/无符号整数组装）
        int count = 0;
        for (int day = dayOfMonth; day >= 1; day--) {
            Boolean signed = stringRedisTemplate.opsForValue().getBit(key, day - 1);
            if (Boolean.TRUE.equals(signed)) {
                count++;
            } else {
                break;
            }
        }
        return Result.ok(count);
    }

    /**
     * 更新当前登录用户的资料（昵称 / 头像）。
     * <p>
     * 只 set 传入的非空字段：MyBatis-Plus 默认忽略实体里的 null 字段（字段策略 NOT_NULL），
     * 因此改昵称不会把头像清空，反之亦然。
     */
    @Override
    public Result updateInfo(UserDTO dto) {
        Long userId = UserHolder.getUser().getId();
        // 长度兜底：tb_user.nick_name 是 varchar(32)、icon 是 varchar(255)，
        // 超长会直接抛 SQL 异常。前端有 maxlength，但接口可被直接调用。
        if (dto.getNickName() != null && dto.getNickName().length() > 32) {
            return Result.fail("昵称不能超过 32 个字");
        }
        if (dto.getIcon() != null && dto.getIcon().length() > 255) {
            return Result.fail("头像链接过长");
        }
        User user = new User();
        user.setId(userId);
        if (StrUtil.isNotBlank(dto.getNickName())) {
            user.setNickName(dto.getNickName());
        }
        if (StrUtil.isNotBlank(dto.getIcon())) {
            user.setIcon(dto.getIcon());
        }
        updateById(user);
        return Result.ok();
    }

    /**
     * 计算当前时间到「本月最后一刻（23:59:59）」的剩余秒数，用作签到 key 的 TTL。
     */
    private long secondsToMonthEnd(LocalDateTime now) {
        LocalDateTime monthEnd = now.with(TemporalAdjusters.lastDayOfMonth())
                .withHour(23).withMinute(59).withSecond(59);
        return Duration.between(now, monthEnd).getSeconds();
    }

    // ==================== 私有方法 ====================

    /**
     * 验证码登录
     */
    private String loginByCode(LoginFormDTO loginForm) {
        String phone = loginForm.getPhone();
        String code = loginForm.getCode();

        if (RegexUtils.isCodeInvalid(code)) {
            throw new BizException("验证码格式错误");
        }

        String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY + phone);
        if (cacheCode == null || !cacheCode.equals(code)) {
            throw new BizException("验证码错误或已失效");
        }

        User user = query().eq("phone", phone).one();
        if (user == null) {
            user = createUserWithPhone(phone);
        }

        // 验证码一次性消费，校验通过立刻删除，防止重放
        stringRedisTemplate.delete(RedisConstants.LOGIN_CODE_KEY + phone);
        return createToken(user);
    }

    /**
     * 密码登录。相比验证码登录多了防暴力破解和数据留存升级的处理。
     */
    private String loginByPassword(LoginFormDTO loginForm) {
        String phone = loginForm.getPhone();
        String rawPassword = loginForm.getPassword();
        String errorKey = RedisConstants.LOGIN_PWD_ERROR_KEY + phone;

        // 1. 检查账号是否已被锁定（连续错误次数达到阈值）
        String errorCountStr = stringRedisTemplate.opsForValue().get(errorKey);
        int errorCount = StrUtil.isBlank(errorCountStr) ? 0 : Integer.parseInt(errorCountStr);
        if (errorCount >= RedisConstants.LOGIN_PWD_MAX_ERROR) {
            Long ttl = stringRedisTemplate.getExpire(errorKey, TimeUnit.MINUTES);
            throw new BizException("密码错误次数过多，账号已锁定，请 " + Math.max(ttl, 1) + " 分钟后再试");
        }

        // 2. 查询用户
        User user = query().eq("phone", phone).one();
        if (user == null) {
            throw new BizException("账号不存在，请先使用验证码登录");
        }

        // 3. 校验是否设置过密码
        String storedPassword = user.getPassword();
        if (StrUtil.isBlank(storedPassword)) {
            throw new BizException("该账号尚未设置密码，请使用验证码登录后在「我的」中设置");
        }

        // 4. 比对密码（自动兼容旧 md5 格式与历史明文）
        if (!PasswordUtil.matches(rawPassword, storedPassword)) {
            Long count = stringRedisTemplate.opsForValue().increment(errorKey);
            if (count != null && count == 1) {
                // 第一次失败时设置计数窗口，之后 TTL 不会刷新，窗口到点自动解锁
                stringRedisTemplate.expire(errorKey, RedisConstants.LOGIN_PWD_LOCK_TTL, TimeUnit.MINUTES);
            }
            int remain = RedisConstants.LOGIN_PWD_MAX_ERROR - (count == null ? 1 : count.intValue());
            throw new BizException(remain > 0
                    ? "密码错误，还可尝试 " + remain + " 次"
                    : "密码错误次数过多，账号已锁定，请稍后再试");
        }

        // 5. 登录成功，清空错误计数
        stringRedisTemplate.delete(errorKey);

        // 6. 老密文平滑升级：MD5/明文 → BCrypt
        if (PasswordUtil.needsUpgrade(storedPassword)) {
            String newEncoded = PasswordUtil.encode(rawPassword);
            lambdaUpdate()
                    .eq(User::getId, user.getId())
                    .set(User::getPassword, newEncoded)
                    .update();
            user.setPassword(newEncoded);
            log.info("用户 {} 的旧格式密码已自动升级为 BCrypt", phone);
        }

        return createToken(user);
    }

    /**
     * 生成 token 并把脱敏后的用户信息写入 Redis
     */
    private String createToken(User user) {
        String token = RandomUtil.randomString(32);
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
        String tokenKey = RedisConstants.LOGIN_USER_KEY + token;

        // Redis Hash 的每个字段值都必须是字符串，借助 Hutool 的字段编辑器统一转换；
        // setIgnoreNullValue 避免把 null 写进去后再读出来变成 "null" 字符串
        Map<String, Object> userMap = BeanUtil.beanToMap(userDTO, new HashMap<>(),
                CopyOptions.create()
                        .setIgnoreNullValue(true)
                        .setFieldValueEditor((fieldName, fieldValue) ->
                                fieldValue == null ? null : fieldValue.toString()));

        stringRedisTemplate.opsForHash().putAll(tokenKey, userMap);
        stringRedisTemplate.expire(tokenKey, RedisConstants.LOGIN_USER_TTL, TimeUnit.MINUTES);

        log.debug("用户 {} 登录成功，token 有效期 {} 分钟", user.getPhone(), RedisConstants.LOGIN_USER_TTL);
        return token;
    }

    private User createUserWithPhone(String phone) {
        User user = new User();
        user.setPhone(phone);
        user.setNickName(SystemConstants.USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));
        save(user);
        log.debug("新用户自动注册成功：{}", phone);
        return user;
    }
}
