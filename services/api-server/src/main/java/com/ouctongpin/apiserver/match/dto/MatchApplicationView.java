package com.ouctongpin.apiserver.match.dto;

import lombok.Data;

/** 申请列表/创建/接受共用响应；counterpart 是对侧的展示字段，便于收件箱直接渲染。 */
@Data
public class MatchApplicationView {
    private Long id;
    private Long applicantUserId;
    private Long targetUserId;
    private String source;
    /** 对人申请返回 null，对事申请返回需求 id。 */
    private Long demandId;
    private String status;
    private String context;
    /** 收件箱里是申请人，发件箱里是申请对象。 */
    private Long counterpartUserId;
    private String counterpartNickname;
    private String createdAt;
}
