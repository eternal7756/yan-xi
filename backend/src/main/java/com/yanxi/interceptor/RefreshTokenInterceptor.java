package com.yanxi.interceptor;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.yanxi.dto.UserDTO;
import com.yanxi.utils.RedisConstants;
import com.yanxi.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Token 刷新拦截器（order 更小，先执行）。
 * <p>
 * 职责单一：<strong>只要带着合法 token 的请求，就刷新 TTL 并把用户信息放进 ThreadLocal</strong>，
 * 自身不做任何拦截决策，永远 return true。
 * <p>
 * 为什么必须拆成「刷新」+「鉴权」两个拦截器：
 * 如果把刷新逻辑写在单点登录拦截器里，那么用户在不需要登录的页面（首页、空间列表）浏览时，
 * 拦截器直接放行、token 永远不会被续期；等他过一阵子点「我的」这种需要登录的功能时，
 * token 已经过期，就被莫名其妙踢到登录页。拆分之后，不管访问什么路径，
 * 只要带了合法 token 就会自动续期，这才是正确的 session 语义。
 *
 * @author 李石
 */
@Slf4j
public class RefreshTokenInterceptor implements HandlerInterceptor {

    private final StringRedisTemplate stringRedisTemplate;

    public RefreshTokenInterceptor(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 1. 获取请求头中的 token
        String token = request.getHeader("authorization");
        if (StrUtil.isBlank(token)) {
            // 没有 token 说明未登录，放行给后面的鉴权拦截器处理
            return true;
        }

        // 2. 基于 token 查询 Redis 中的用户
        String key = RedisConstants.LOGIN_USER_KEY + token;
        Map<Object, Object> userMap = stringRedisTemplate.opsForHash().entries(key);
        if (userMap.isEmpty()) {
            // token 不存在或已过期，同样交给鉴权拦截器兜底
            return true;
        }

        // 3. 转换用户信息。存 Redis 之前已经把字段都序列化成字符串，
        //    UserDTO 里的 nickName/icon 本身是 String；id 是 Long 需要 Hutool 转换
        UserDTO userDTO = BeanUtil.fillBeanWithMap(userMap, new UserDTO(), false);

        // 4. 写入 ThreadLocal
        UserHolder.saveUser(userDTO);

        // 5. 刷新 token 有效期（无论本次请求是否需要鉴权）
        stringRedisTemplate.expire(key, RedisConstants.LOGIN_USER_TTL, TimeUnit.MINUTES);

        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        // 必须移除！Tomcat 的线程是复用的，不清理会导致：
        //   1. ThreadLocal 内存泄漏
        //   2. 下一个复用该线程的请求读到上一个用户的身份（串号）
        UserHolder.removeUser();
    }
}
