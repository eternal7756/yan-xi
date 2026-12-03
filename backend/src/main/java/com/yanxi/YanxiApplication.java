package com.yanxi;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * exposeProxy = true 是为了支持 AopContext.currentProxy()：
 * 抢座异步落库时，消费线程在同类内部调用 @Transactional 方法，
 * 直接调用会绕过 AOP 代理导致事务失效，必须暴露代理对象。
 */
@MapperScan("com.yanxi.mapper")
@SpringBootApplication
@EnableAspectJAutoProxy(exposeProxy = true)
@EnableScheduling
public class YanxiApplication {

    public static void main(String[] args) {
        SpringApplication.run(YanxiApplication.class, args);
    }

}
