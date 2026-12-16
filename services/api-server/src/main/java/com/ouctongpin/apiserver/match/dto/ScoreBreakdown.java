package com.ouctongpin.apiserver.match.dto;

import lombok.Data;

import java.util.List;

/** 契合度评分维度拆解；推荐理由卡（#15）直接展示这些字段。 */
@Data
public class ScoreBreakdown {
    /** 最终契合度百分比，0..100；雷点冲突按条扣分，不再强制归零。 */
    private int score;
    private int sharedInterests;
    private int wantHits;
    private int sharedSkills;
    /** 雷点冲突数：每条扣 15 分，compatible 置 false 用于提示与排序沉底。 */
    private int tabooHits;
    private Double distanceKm;
    private int distanceBonus;
    /** 是否无雷点冲突；命中为 false，调用方排序沉底并提示风险，但不隐藏。 */
    private boolean compatible = true;
    /** 命中的雷点标签，供前端说明否决原因。 */
    private List<String> blockedTags = List.of();
}
