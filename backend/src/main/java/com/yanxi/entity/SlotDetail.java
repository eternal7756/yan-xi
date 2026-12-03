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
 * <p>
 * 抢座座位表，与座位是一对一关系
 * </p>
 *
 * @author 虎哥
 * @since 2022-01-04
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("tb_slot_detail")
public class SlotDetail implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 关联的座位时段 id
     */
    @TableId(value = "slot_id", type = IdType.INPUT)
    private Long slotId;

    /**
     * 库存
     */
    private Integer stock;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 生效时间
     */
    private LocalDateTime beginTime;

    /**
     * 失效时间（抢购窗口；与可预约时段 slot_* 区分）
     */
    private LocalDateTime endTime;

    /**
     * 可预约日期（抢座语义：一张抢座时段 = 一个可预约时段）
     */
    private java.time.LocalDate slotDate;

    /**
     * 可预约时段开始
     */
    private java.time.LocalTime slotStart;

    /**
     * 可预约时段结束
     */
    private java.time.LocalTime slotEnd;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;


}
