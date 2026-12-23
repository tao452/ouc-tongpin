package com.ouctongpin.apiserver.match.dto;

import lombok.Data;

import java.util.List;

/** 首页推荐卡：一个人的画像卡 + 契合度 + 推荐理由维度。 */
@Data
public class RecommendationItem {
    private Long userId;
    private String nickname;
    private String avatarUrl;
    /** 关于我。 */
    private String bio;
    private List<String> interestTags;
    private List<String> tabooTags;
    private List<String> wantTags;
    /** 契合度百分比 0..100：只由匹配层决定，推荐分发信号不改写此值。 */
    private Integer score;
    private Integer profileScore;
    private boolean activityOnly;
    /** 推荐层排序分：仅首页每日推荐启用（匹配分 + 信用/多样性/新鲜度）；一键匹配时等于 score。 */
    private Integer rankScore;
    private String selectedScene;
    private Boolean sceneMatched;
    private List<String> sceneMatchTags;
    private String reason;
    private Double distanceKm;
    /** 推荐理由维度，供 #15 展示「我们哪里同频」。 */
    private Integer sharedInterests;
    private Integer wantHits;
    private Integer tabooHits;
    /** 雷点命中为 false：前端须提示「已扣分请谨慎选择」并排序沉底，不得当作正常推荐。 */
    private Boolean compatible = true;
    /** 命中的雷点标签。 */
    private List<String> blockedTags = List.of();
}
