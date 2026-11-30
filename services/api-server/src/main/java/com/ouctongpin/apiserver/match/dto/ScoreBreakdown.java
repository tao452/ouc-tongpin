package com.ouctongpin.apiserver.match.dto;

import lombok.Data;

/** 契合度评分维度拆解；推荐理由卡（#15）直接展示这些字段。 */
@Data
public class ScoreBreakdown {
    /** 最终契合度百分比，0..100。 */
    private int score;
    private int sharedInterests;
    private int wantHits;
    private int sharedSkills;
    /** 雷点冲突数（减分项）。 */
    private int tabooHits;
    private Double distanceKm;
    private int distanceBonus;
}
