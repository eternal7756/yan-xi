package com.yanxi.interceptor;

import com.yanxi.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * 单点登录鉴权拦截器（order 更大，后执行）。
 * <p>
 * 前面的 {@link RefreshTokenInterceptor} 已经把用户放进 ThreadLocal，
 * 这里只负责一件事：判断有没有用户，没有就返回 401。
 * <p>
 * 返回 401 而不是 Result.fail("请先登录") 是刻意的：
 * 前端 axios 响应拦截器里已经约定 401 就跳转 /login.html（见前端请求拦截器），
 * 这是前后端既定的契约，后端照此返回即可。
 *
 * @author 李石
 */
@Slf4j
public class LoginInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (UserHolder.getUser() == null) {
            // 未登录，直接返回 401，由前端 axios 拦截器跳转到登录页
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            log.debug("请求未登录，已返回 401：{}", request.getRequestURI());
            return false;
        }
        return true;
    }
}
