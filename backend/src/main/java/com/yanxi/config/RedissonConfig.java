package com.yanxi.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Redisson 客户端配置。
 * <p>
 * 这里刻意没有引入 redisson-spring-boot-starter：那个 starter 会接管 RedisAutoConfiguration，
 * 把 StringRedisTemplate 底层的连接工厂换成 Redisson 的实现。本项目希望保持
 * StringRedisTemplate 走 Lettuce、RedissonClient 走自己的连接池互不影响，便于排查问题，
 * 也避免 Spring Boot 2.3.x 与高版本 starter 的兼容性风险。
 *
 * @author 李石
 */
@Configuration
public class RedissonConfig {

    @Value("${redisson.address}")
    private String address;

    @Value("${redisson.password}")
    private String password;

    @Value("${redisson.timeout:3000}")
    private Integer timeout;

    @Value("${redisson.connection-pool-size:16}")
    private Integer connectionPoolSize;

    @Value("${redisson.connection-minimum-idle-size:4}")
    private Integer connectionMinimumIdleSize;

    @Value("${redisson.database:0}")
    private Integer database;

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient() {
        Config config = new Config();
        SingleServerConfig singleServer = config.useSingleServer()
                .setAddress(address)
                .setTimeout(timeout)
                .setConnectionPoolSize(connectionPoolSize)
                .setConnectionMinimumIdleSize(connectionMinimumIdleSize)
                .setDatabase(database);
        if (password != null && !password.trim().isEmpty()) {
            singleServer.setPassword(password);
        }
        return Redisson.create(config);
    }
}
