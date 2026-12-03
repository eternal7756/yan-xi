package com.yanxi.controller;


import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yanxi.dto.Result;
import com.yanxi.entity.Space;
import com.yanxi.service.ISpaceService;
import com.yanxi.utils.SystemConstants;
import org.springframework.web.bind.annotation.*;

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
@RequestMapping("/space")
public class SpaceController {

    @Resource
    public ISpaceService spaceService;

    /**
     * 根据id查询空间信息
     * @param id 空间id
     * @return 空间详情数据
     */
    @GetMapping("/{id}")
    public Result querySpaceById(@PathVariable("id") Long id) {
        return spaceService.queryById(id);
    }

    /**
     * 新增空间信息
     * @param space 空间数据
     * @return 空间id
     */
    @PostMapping
    public Result saveSpace(@RequestBody Space space) {
        // 写入数据库
        spaceService.save(space);
        // 返回店铺id
        return Result.ok(space.getId());
    }

    /**
     * 更新空间信息
     * @param space 空间数据
     * @return 无
     */
    @PutMapping
    public Result updateSpace(@RequestBody Space space) {
        return spaceService.update(space);
    }

    /**
     * 根据空间类型分页查询空间信息
     * @param typeId 空间类型
     * @param current 页码
     * @return 空间列表
     */
    @GetMapping("/of/type")
    public Result querySpaceByType(
            @RequestParam("typeId") Integer typeId,
            @RequestParam(value = "current", defaultValue = "1") Integer current
    ) {
        // typeId=0（或 null）表示「不限类型」：不加条件查全部。
        // 之前无条件 eq("type_id", 0) 精确匹配，而库里没有 type_id=0 的空间，
        // 导致 Agent 的 browse_spaces_by_type() 默认调用（type_id=0）永远返回空。
        LambdaQueryWrapper<Space> wrapper = new LambdaQueryWrapper<>();
        if (typeId != null && typeId > 0) {
            wrapper.eq(Space::getTypeId, typeId);
        }
        Page<Space> page = spaceService.page(new Page<>(current, SystemConstants.DEFAULT_PAGE_SIZE), wrapper);
        // 返回数据
        return Result.ok(page.getRecords());
    }

    /**
     * 根据空间名称关键字分页查询空间信息
     * @param name 空间名称关键字
     * @param current 页码
     * @return 空间列表
     */
    @GetMapping("/of/name")
    public Result querySpaceByName(
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "current", defaultValue = "1") Integer current
    ) {
        // 根据类型分页查询
        Page<Space> page = spaceService.query()
                .like(StrUtil.isNotBlank(name), "name", name)
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        // 返回数据
        return Result.ok(page.getRecords());
    }

    /**
     * 根据空间类型 + 当前位置查询附近学习空间（Redis GEO）
     * @param typeId 空间类型
     * @param x 当前经度
     * @param y 当前纬度
     * @param current 页码
     * @return 附近学习空间列表（含 distance 字段，单位：米）
     */
    @GetMapping("/nearby")
    public Result querySpaceByLocation(
            @RequestParam(value = "typeId", defaultValue = "0") Integer typeId,
            @RequestParam("x") Double x,
            @RequestParam("y") Double y,
            @RequestParam(value = "current", defaultValue = "1") Integer current
    ) {
        return spaceService.querySpaceByLocation(typeId, x, y, current);
    }

    /**
     * 查询某学习空间当日热度（独立访客数，HyperLogLog 近似统计）
     * @param id 空间 id
     * @return 当日热度
     */
    @GetMapping("/hot/{id}")
    public Result querySpaceHot(@PathVariable("id") Long id) {
        return spaceService.querySpaceUv(id);
    }
}
