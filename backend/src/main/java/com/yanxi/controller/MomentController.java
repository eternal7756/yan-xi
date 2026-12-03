package com.yanxi.controller;


import com.yanxi.dto.Result;
import com.yanxi.entity.Moment;
import com.yanxi.service.IMomentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;

/**
 * <p>
 * 前端控制器
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@RestController
@RequestMapping("/moment")
public class MomentController {

    @Resource
    private IMomentService blogService;

    @PostMapping
    public Result saveMoment(@RequestBody Moment blog) {
        return blogService.saveMoment(blog);
    }

    @PutMapping("/like/{id}")
    public Result likeMoment(@PathVariable("id") Long id) {
        return blogService.likeMoment(id);
    }

    /**
     * 我的学习动态。
     * <p>
     * 排序与作者信息填充都放在 Service 里（{@code MomentServiceImpl#queryMyMoment}）：
     * 早先写在 Controller 里既没有 order by（导致刚发的动态沉在最后），
     * 也没填充昵称头像。
     */
    @GetMapping("/of/me")
    public Result queryMyMoment(@RequestParam(value = "current", defaultValue = "1") Integer current) {
        return blogService.queryMyMoment(current);
    }

    @GetMapping("/hot")
    public Result queryHotMoment(@RequestParam(value = "current", defaultValue = "1") Integer current) {
        // 作者信息、点赞状态由 service 统一填充（批量查询，避免 N+1）
        return blogService.queryHotMoment(current);
    }

    /**
     * 笔记详情。注意路径 /blog/{id} 会与 /blog/hot 等字面量路径冲突，
     * Spring MVC 会优先匹配更具体的字面量路径，所以 /blog/hot 不会被当成 id=hot。
     */
    @GetMapping("/{id}")
    public Result queryMomentById(@PathVariable("id") Long id) {
        return blogService.queryMomentById(id);
    }

    /**
     * 点赞排行榜 Top5
     */
    @GetMapping("/likes/{id}")
    public Result queryMomentLikes(@PathVariable("id") Long id) {
        return blogService.queryMomentLikes(id);
    }

    /**
     * 关注的人发布的笔记（Feed 流，滚动分页）
     *
     * @param max    上次拉取到的最小时间戳，首次可不传
     * @param offset 在该时间戳上的偏移量
     */
    @GetMapping("/of/follow")
    public Result queryMomentOfFollow(
            @RequestParam(value = "lastId", required = false) Long max,
            @RequestParam(value = "offset", defaultValue = "0") Integer offset) {
        return blogService.queryMomentOfFollow(max, offset);
    }
}
