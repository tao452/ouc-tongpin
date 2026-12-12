package com.ouctongpin.apiserver.match.dto;

import lombok.Data;

import java.util.List;

/** 契合度评分维度拆解；推荐理由卡（#15）直接展示这些字段。 */
@Data
public class ScoreBreakdown {
    /** 最终契合度百分比，0..100；雷点冲突时为 0。 */
    private int score;
    private int sharedInterests;
    private int wantHits;
    private int sharedSkills;
    /** 雷点冲突数：硬否决项，命中即不推荐，不再做软扣分。 */
    private int tabooHits;
    private Double distanceKm;
    private int distanceBonus;
    /** 是否可推荐；雷点命中为 false，调用方须排到末尾并提示「不建议」。 */
    private boolean compatible = true;
    /** 命中的雷点标签，供前端说明否决原因。 */
    private List<String> blockedTags = List.of();
}
