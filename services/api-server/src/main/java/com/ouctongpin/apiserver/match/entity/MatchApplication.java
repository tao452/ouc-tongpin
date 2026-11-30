package com.ouctongpin.apiserver.match.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * US-19 申请成为搭子：推荐卡 / 需求详情 / 24h 状态三个入口共用一张表。
 * 身份只来自 JWT；demandId=0 表示对人申请（PROFILE / STATUS），非 0 表示对事申请（NEEDS）。
 */
@Data
@TableName("match_application")
public class MatchApplication {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long applicantUserId;
    private Long targetUserId;
    /** PROFILE / NEEDS / STATUS */
    private String source;
    /** 0 = 对人申请；>0 = buddy_demand.id */
    private Long demandId;
    /** PENDING / ACCEPTED / REJECTED */
    private String status;
    /** STATUS 入口自动带「回应你的状态」上下文；其余入口可空。 */
    private String context;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer deleted;
}
