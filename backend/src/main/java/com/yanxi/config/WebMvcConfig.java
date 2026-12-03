package com.yanxi.config;

import com.yanxi.interceptor.LoginInterceptor;
import com.yanxi.interceptor.RefreshTokenInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.annotation.Resource;

/**
 * MVC 配置：注册登录拦截器。
 * <p>
 * 注意 order 的语义：<strong>order 值越小，拦截器越先执行</strong>。
 * 因此必须先执行 {@link RefreshTokenInterceptor} 把用户放进 ThreadLocal，
 * 再由 {@link LoginInterceptor} 根据用户是否存在决定是否放行。
 *
 * @author 李石
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 第一个拦截器：拦截所有请求，负责刷新 token TTL + 填充 ThreadLocal
        registry.addInterceptor(new RefreshTokenInterceptor(stringRedisTemplate))
                .addPathPatterns("/**")
                .order(0);

        // 第二个拦截器：负责鉴权，只放行真正不需要登录的路径
        registry.addInterceptor(new LoginInterceptor())
                .addPathPatterns("/**")
                .excludePathPatterns(
                        "/user/code",          // 发送验证码
                        "/user/login",         // 登录（验证码 / 密码）
                        "/user/password/reset", // 忘记密码：凭验证码重置，必须放行否则用户无法自救
                        "/space/**",           // 学习空间查询
                        "/space-type/**",      // 空间类型
                        "/slot/list/**",      // 空间可预约时段列表
                        "/moment/hot",         // 热门学习动态
                        "/user/info/**",       // 个人主页（查看他人资料免登录）
                        "/blog-comments/list/**", // 评论列表：游客也能看评论（发表评论仍需登录）
                        "/agent/**"            // AI 助手入口：匿名可问答(闲聊/FAQ)，已登录则透传 token 查个人数据
                        /*
                         * 这里刻意没有像常见写法那样放行 "/slot/**"：
                         * 那会把 POST /slot（新增可预约时段）和 POST /slot/limited（新增限时抢座时段）
                         * 一并放开，等于任何人都能给自己加时段。改成精确放行 list 即可。
                         * 同理 "/upload/**" 也不放行 —— 图片上传是登录用户的操作。
                         */
                )
                .order(1);
    }
}
