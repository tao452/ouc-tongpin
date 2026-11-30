package com.ouctongpin.apiserver.match.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** POST /api/match/applications 请求体。applicantUserId 只从 JWT 取，不允许客户端自报。 */
@Data
public class ApplyReq {
    @NotNull(message = "申请对象不能为空")
    private Long targetUserId;

    /** PROFILE（首页推荐卡）/ NEEDS（需求详情）/ STATUS（回应状态） */
    @NotBlank(message = "申请来源不能为空")
    private String source;

    /** source=NEEDS 时必填；其余入口忽略并归零。 */
    private Long demandId;

    @Size(max = 200, message = "申请附言最多 200 字")
    private String context;
}
