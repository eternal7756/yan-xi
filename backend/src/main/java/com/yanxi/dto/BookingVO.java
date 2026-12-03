package com.yanxi.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 预约订单的展示对象（研席「我的预约」用）。
 * <p>
 * 订单本体字段来自 {@code tb_booking}，时段与空间信息由 Service
 * 批量关联查询后填充，前端可直接展示「预约了哪个空间、什么时段、核销码是多少」。
 *
 * @author 李石
 */
@Data
public class BookingVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 订单号（同时也是预约凭证主键） */
    private Long id;

    private Long userId;

    private Long slotId;

    /**
     * 订单状态：1 未支付；2 已预约（已支付，待到店）；3 已核销；4 已取消；5 退款中；6 已退款
     */
    private Integer status;

    /** 到店核销码（下单时生成，商家扫码/输码核销） */
    private String verifyCode;

    private LocalDateTime createTime;

    private LocalDateTime payTime;

    /** 核销时间，未核销为 null */
    private LocalDateTime useTime;

    // ===== 关联展示字段 =====

    /** 可预约时段标题 */
    private String slotTitle;

    /** 时段副标题（如"工作日 2 小时体验"） */
    private String slotSubTitle;

    /** 实付金额（单位：分） */
    private Long payValue;

    /** 所属学习空间 id */
    private Long spaceId;

    /** 所属学习空间名称 */
    private String spaceName;

    /** 所属学习空间首图 */
    private String spaceImage;
}
