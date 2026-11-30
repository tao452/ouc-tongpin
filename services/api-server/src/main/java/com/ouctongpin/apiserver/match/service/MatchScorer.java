package com.ouctongpin.apiserver.match.service;

import com.ouctongpin.apiserver.match.dto.ScoreBreakdown;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 纯函数契合度算法（US-12 欠账，Beta 重构修正版）。
 *
 * 设计口径：只用稳定画像标签，情绪 / 24h 状态不进算法（瞬时情绪参与匹配说不通）。
 * 基准 40 分，四项加减后封顶 100、下限 0：
 *   - 兴趣交集（我喜欢 ↔ 对方喜欢）     每个 +12
 *   - 想找类型命中（我想找 ↔ 对方兴趣/技能，或反之） 每个 +10
 *   - 活动偏好交集（技能标签）          每个 +6
 *   - 雷点冲突（任一方标签命中对方雷点） 每个 -15
 *   - 距离（Haversine km）             5km 内 +10，每远 5km 递减，最低 0
 *
 * 无状态、无外部依赖，便于单元测试；所有入参允许为空（画像未填时给出保守分）。
 */
public final class MatchScorer {

    private MatchScorer() {}

    /** 计算契合度并返回可展示的维度拆解（推荐理由 #15 的数据源）。 */
    public static ScoreBreakdown score(List<String> myInterests, List<String> mySkills,
                                       List<String> myTaboos, List<String> myWants,
                                       List<String> otherInterests, List<String> otherSkills,
                                       List<String> otherTaboos, List<String> otherWants,
                                       Double distanceKm) {
        Set<String> mine = all(myInterests, mySkills, myWants);
        Set<String> theirs = all(otherInterests, otherSkills, otherWants);

        // 兴趣交集
        int sharedInterests = intersection(myInterests, otherInterests).size();
        // 想找类型命中：我想找 ∩ 对方(兴趣∪技能∪想找) + 对方想找 ∩ 我(兴趣∪技能)
        int wantHits = 0;
        wantHits += intersection(myWants, theirs).size();
        wantHits += intersection(otherWants, mine).size();
        // 活动偏好交集（技能标签）
        int sharedSkills = intersection(mySkills, otherSkills).size();
        // 雷点冲突：对方任一标签命中我的雷点 + 我任一标签命中对方雷点
        int tabooHits = intersection(myTaboos, theirs).size()
                + intersection(otherTaboos, mine).size();

        int base = 40;
        int score = base
                + sharedInterests * 12
                + wantHits * 10
                + sharedSkills * 6
                - tabooHits * 15
                + distanceBonus(distanceKm);
        score = Math.max(0, Math.min(100, score));

        ScoreBreakdown b = new ScoreBreakdown();
        b.setScore(score);
        b.setSharedInterests(sharedInterests);
        b.setWantHits(wantHits);
        b.setSharedSkills(sharedSkills);
        b.setTabooHits(tabooHits);
        b.setDistanceKm(distanceKm);
        b.setDistanceBonus(distanceBonus(distanceKm));
        return b;
    }

    /** 5km 内 +10；之后每远 5km 减 2，最低 0；无坐标得 0。 */
    public static int distanceBonus(Double distanceKm) {
        if (distanceKm == null) return 0;
        if (distanceKm <= 5) return 10;
        int bonus = 10 - (int) ((distanceKm - 5) / 5 + 1) * 2;
        return Math.max(0, bonus);
    }

    private static Set<String> all(List<String>... groups) {
        Set<String> result = new HashSet<>();
        for (List<String> group : groups) {
            if (group != null) result.addAll(group);
        }
        return result;
    }

    private static Set<String> intersection(List<String> a, Set<String> b) {
        Set<String> result = new HashSet<>();
        if (a == null || b == null) return result;
        for (String s : a) {
            if (b.contains(s)) result.add(s);
        }
        return result;
    }

    private static Set<String> intersection(List<String> a, List<String> b) {
        return intersection(a, b == null ? Set.of() : new HashSet<>(b));
    }
}
