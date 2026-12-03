package com.yanxi.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 全局 Jackson 配置：把 Long / long 序列化为字符串。
 *
 * <p>背景：订单号用雪花算法生成，是 18~19 位长整数（如 530480778052632583），
 * 超过 JavaScript 的安全整数上限（2^53-1，约 16 位）。如果 JSON 里输出为数字，
 * 浏览器 JSON.parse 后会丢失精度（末位被四舍五入），前端拿这个错 ID 调支付接口
 * 就报「订单不存在」——明明列表里看得到，一点就找不到。
 *
 * <p>解法：后端统一把 Long 序列化成字符串（JSON 里是 "530480778052632583"），
 * JS 当字符串处理就不会丢精度；前端传回字符串，Spring 会自动转成 Long 入参。
 * 这是分布式系统里雪花 ID 传前端的标准做法，一次配置全局生效。
 */
@Configuration
public class JacksonConfig {

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer longToStringCustomizer() {
        return builder -> {
            SimpleModule module = new SimpleModule();
            module.addSerializer(Long.class, ToStringSerializer.instance);
            module.addSerializer(Long.TYPE, ToStringSerializer.instance);
            builder.modulesToInstall(module);
        };
    }
}
