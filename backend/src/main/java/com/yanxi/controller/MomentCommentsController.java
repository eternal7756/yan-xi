package com.yanxi.controller;


import com.yanxi.dto.Result;
import com.yanxi.entity.MomentComments;
import com.yanxi.service.IMomentCommentsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;

/**
 * <p>
 *  前端控制器
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@RestController
@RequestMapping("/blog-comments")
public class MomentCommentsController {

    @Resource
    private IMomentCommentsService blogCommentsService;

    /**
     * 评论列表（GET /blog-comments/list/{blogId}）。
     * 该路径在登录拦截器里被放行，游客也能看到评论。
     */
    @GetMapping("/list/{blogId}")
    public Result listComments(@PathVariable("blogId") Long blogId) {
        return Result.ok(blogCommentsService.queryByMomentId(blogId));
    }

    /**
     * 发表评论（POST /blog-comments），需要登录。
     */
    @PostMapping
    public Result addComment(@RequestBody MomentComments comment) {
        try {
            blogCommentsService.addComment(comment.getMomentId(), comment.getContent());
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
        return Result.ok();
    }
}
