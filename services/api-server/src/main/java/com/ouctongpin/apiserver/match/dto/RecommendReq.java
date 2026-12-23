package com.ouctongpin.apiserver.match.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.util.Set;

/** POST /api/match/recommendations 请求体。userId 永远来自 token，不在此暴露。 */
@Data
public class RecommendReq {
    /** 可选活动偏好：具体标签归入活动类别后与画像按 30:70 加权；空表示只按画像推荐。 */
    private String scene;

    /** 首页可选严格活动筛选，其他调用方仍使用偏好加权。 */
    private boolean sceneOnly;

    /** 当前偏好下本轮已展示的同学，在截取前排除。 */
    private Set<Long> excludeUserIds = Set.of();

    @Min(value = -90, message = "纬度不合法")
    @Max(value = 90, message = "纬度不合法")
    private Double myLatitude;

    @Min(value = -180, message = "经度不合法")
    @Max(value = 180, message = "经度不合法")
    private Double myLongitude;

    @Min(value = 1, message = "size 至少为 1")
    @Max(value = 50, message = "size 最多 50")
    private Integer size = 10;
}
