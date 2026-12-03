package com.yanxi.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 学习动态评论的展示对象。
 * <p>
 * 相比实体 {@code MomentComments}，额外带上评论者的头像与昵称，
 * 这两个字段由 Service 批量查用户后填充（避免逐条查库造成 N+1）。
 *
 * @author 李石
 */
@Data
public class CommentVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;

    private Long userId;

    private Long momentId;

    private String content;

    private Integer liked;

    private LocalDateTime createTime;

    /** 评论者头像（来自 tb_user.icon） */
    private String icon;

    /** 评论者昵称（来自 tb_user.nick_name） */
    private String name;
}
