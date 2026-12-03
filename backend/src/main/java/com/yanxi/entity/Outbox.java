package com.yanxi.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 事务发件箱（Transactional Outbox）：
 * 业务写主表的同时，在同一本地事务内插入一条待搬运事件，
 * 由后台定时 worker 异步读取并推送到最终目的地（这里是粉丝 Feed 收件箱），
 * 解决「先落库再推 Feed」在 Redis 异常时导致的推送丢失 / 前端重试产生重复动态问题。
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("tb_outbox")
public class Outbox implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 业务主键，如 momentId */
    private String aggregateId;

    /** 事件类型，如 MOMENT_PUBLISHED */
    private String eventType;

    /** 事件内容，JSON 字符串，如 {"momentId":1,"authorId":2,"ts":1700000000000} */
    private String payloadJson;

    /** 0=待发送 1=已发送 2=失败 */
    private Integer status;

    /** 已重试次数 */
    private Integer retryCount;

    private LocalDateTime createTime;
    private LocalDateTime sentTime;

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_SENT = 1;
    public static final int STATUS_FAILED = 2;
}
