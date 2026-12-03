package com.yanxi.utils;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.regex.Pattern;

/**
 * 密码加密工具类。
 * <p>
 * 为什么不用项目原有的 {@link PasswordEncoder}（MD5 + 随机盐）：
 * MD5 被设计成「快」，现代 GPU 每秒能算几十亿次，配上彩虹表基本等于裸奔。
 * 密码必须使用 BCrypt / Argon2 / PBKDF2 这类<strong>故意很慢</strong>的算法，
 * BCrypt 自带随机盐且迭代轮数可调，每次加密结果都不同，天然抗彩虹表。
 * <p>
 * 迁移策略（渐进式升级，不要求一次性洗库）：
 * <ol>
 *   <li>新密码一律用 BCrypt 存储</li>
 *   <li>校验时自动识别旧格式（本项目自带的 {@code salt@md5}、以及历史明文），
 *       比对成功后由调用方把密文升级为 BCrypt</li>
 * </ol>
 * 这样既不停机，也不会让老用户被迫重置密码。
 *
 * @author 李石
 */
public abstract class PasswordUtil {

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder();

    /** 项目原有加密格式：随机盐 + "@" + md5 十六进制(32位) */
    private static final Pattern LEGACY_SALT_MD5 =
            Pattern.compile("^[^@]+@[0-9a-fA-F]{32}$");

    /** BCrypt 密文前缀：$2a$ / $2b$ / $2y$ */
    private static final Pattern BCRYPT_PREFIX =
            Pattern.compile("^\\$2[aby]\\$\\d{2}\\$.{53}$");

    /**
     * 加密新密码，返回 BCrypt 密文。
     */
    public static String encode(String rawPassword) {
        return BCRYPT.encode(rawPassword);
    }

    /**
     * 比对密码，自动兼容三种历史格式。
     *
     * @param rawPassword    用户输入的明文
     * @param storedPassword 数据库中存储的密文
     */
    public static boolean matches(String rawPassword, String storedPassword) {
        if (rawPassword == null || storedPassword == null || storedPassword.isEmpty()) {
            return false;
        }
        // 1) 标准 BCrypt 密文
        if (isBcrypt(storedPassword)) {
            return BCRYPT.matches(rawPassword, storedPassword);
        }
        // 2) 项目原有的 salt@md5 格式
        if (LEGACY_SALT_MD5.matcher(storedPassword).matches()) {
            // 注意 PasswordEncoder.matches 的参数顺序是 (密文, 明文)
            return PasswordEncoder.matches(storedPassword, rawPassword);
        }
        // 3) 历史遗留的明文密码
        return storedPassword.equals(rawPassword);
    }

    /**
     * 是否需要升级为 BCrypt。true 表示当前密文是旧格式或明文。
     */
    public static boolean needsUpgrade(String storedPassword) {
        return storedPassword != null
                && !storedPassword.isEmpty()
                && !isBcrypt(storedPassword);
    }

    public static boolean isBcrypt(String storedPassword) {
        return storedPassword != null && BCRYPT_PREFIX.matcher(storedPassword).matches();
    }
}
