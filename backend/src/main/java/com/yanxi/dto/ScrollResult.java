package com.yanxi.dto;

import lombok.Data;

import java.util.List;

/**
 * Feed 流「滚动分页」结果封装。
 * <p>
 * 为什么不能像 MySQL 那样直接用 offset 分页：Feed 收件箱是按 score(时间戳) 排序的 ZSet，
 * 分页的依据是「上一次拉到的最小时间戳」。如果同一个时间戳下有多条笔记（同一毫秒发布），
 * 只用 minTime 会导致这几条被重复拉取或漏掉，所以还要带一个 offset
 * 记录「该 minTime 下已经取过几条」，下一页从 offset 之后继续取。
 *
 * @author 李石
 */
@Data
public class ScrollResult {

    /**
     * 本次拉取到的笔记列表
     */
    private List<?> list;

    /**
     * 本次结果中最小的时间戳，作为下一次请求的 max
     */
    private Long minTime;

    /**
     * 在 minTime 这个时间戳上的偏移量，作为下一次请求的 offset
     */
    private Integer offset;
}
