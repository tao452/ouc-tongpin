package com.ouctongpin.apiserver.match.service;

import com.ouctongpin.apiserver.match.dto.ScoreBreakdown;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 纯函数契合度算法（US-12，Beta 比例制 + 标签语义匹配版）。
 *
 * 「契合度」是百分比，所以按维度算相似度比例再加权平均：
 *   - 兴趣相似度 = 两集合的加权 Dice（归一后精确=1，概念树同类=0.5/0.25）
 *   - 想找命中率 = 想找标签 ∩ 对方真实属性，同样计语义相似度
 *   - 技能相似度 = 兴趣同款加权 Dice
 *   - 距离便利度 = distanceBonus / 10
 * 权重 兴趣 0.35 / 想找 0.30 / 技能 0.20 / 距离 0.15，合计 1。
 * 某维度双方都无数据时从分母剔除（不惩罚"没填"）；全部无数据得 0。
 *
 * 标签语义两层（TagSemantics）：
 *   1. canonical 同义归一：「打篮球」「蓝球」→「篮球」，写法差异不算分歧；
 *   2. concept 层级部分相似：「篮球」vs「球类」=0.5、「篮球」vs「跑步」=0.25。
 * 正向维度用两层；雷点硬否决只用第 1 层精确归一，避免「雷点篮球 vs 球类」误杀。
 *
 * 真实属性 = 兴趣 ∪ 技能；想找 / 雷点都只是意愿，不代表本人就是那样。
 * 情绪 / 24h 状态不进算法；无外部依赖，便于单元测试。
 */
public final class MatchScorer {

    private MatchScorer() {}

    private static final double W_INTEREST = 0.35;
    private static final double W_WANT = 0.30;
    private static final double W_SKILL = 0.20;
    private static final double W_DISTANCE = 0.15;

    /** 计算契合度并返回可展示的维度拆解（推荐理由 #15 的数据源）。 */
    public static ScoreBreakdown score(List<String> myInterests, List<String> mySkills,
                                       List<String> myTaboos, List<String> myWants,
                                       List<String> otherInterests, List<String> otherSkills,
                                       List<String> otherTaboos, List<String> otherWants,
                                       Double distanceKm) {
        // 真实属性 = 兴趣 ∪ 技能；想找 / 雷点都只是意愿，不代表本人就是那样。
        Set<String> myTraits = canonical(all(myInterests, mySkills));
        Set<String> otherTraits = canonical(all(otherInterests, otherSkills));

        // 雷点冲突只与「真实属性」比对，且只认归一后精确相等，不套概念层级。
        List<String> blockedByMe = tabooHits(myTaboos, otherTraits);
        List<String> blockedByOther = tabooHits(otherTaboos, myTraits);

        ScoreBreakdown b = new ScoreBreakdown();
        // 展示字段保持「项数」语义（前端显示「N 项」），语义匹配上的才算一项。
        b.setSharedInterests(countMatched(myInterests, otherInterests));
        b.setSharedSkills(countMatched(mySkills, otherSkills));
        b.setWantHits(countMatched(myWants, otherTraits) + countMatched(otherWants, myTraits));
        b.setTabooHits(blockedByMe.size() + blockedByOther.size());
        b.setDistanceKm(distanceKm);
        b.setDistanceBonus(distanceBonus(distanceKm));

        // 硬否决：雷点归一后命中即不推荐，契合度归零，并附命中原因。
        if (b.getTabooHits() > 0) {
            List<String> blocked = new ArrayList<>();
            blocked.addAll(blockedByMe);
            blocked.addAll(blockedByOther);
            b.setBlockedTags(blocked);
            b.setCompatible(false);
            b.setScore(0);
            return b;
        }

        // 各维度算相似度（0..1），无数据维度不进分母。
        double weighted = 0;
        double weightUsed = 0;

        double interestSim = dice(myInterests, otherInterests);
        if (hasData(myInterests, otherInterests)) {
            weighted += W_INTEREST * interestSim;
            weightUsed += W_INTEREST;
        }

        double wantSim = wantSimilarity(myWants, otherTraits, otherWants, myTraits);
        if (hasData(myWants) || hasData(otherWants)) {
            weighted += W_WANT * wantSim;
            weightUsed += W_WANT;
        }

        double skillSim = dice(mySkills, otherSkills);
        if (hasData(mySkills, otherSkills)) {
            weighted += W_SKILL * skillSim;
            weightUsed += W_SKILL;
        }

        if (distanceKm != null) {
            weighted += W_DISTANCE * (distanceBonus(distanceKm) / 10.0);
            weightUsed += W_DISTANCE;
        }

        int score = weightUsed == 0 ? 0 : (int) Math.round(100 * weighted / weightUsed);
        b.setScore(Math.max(0, Math.min(100, score)));
        return b;
    }

    /** 5km 内 +10；之后每远 5km 减 2，最低 0；无坐标得 0。 */
    public static int distanceBonus(Double distanceKm) {
        if (distanceKm == null) return 0;
        if (distanceKm <= 5) return 10;
        int bonus = 10 - (int) ((distanceKm - 5) / 5 + 1) * 2;
        return Math.max(0, bonus);
    }

    /**
     * 加权 Dice：双向「每个标签在对方集合里的最佳语义相似度」之和 ÷ 两边标签总数。
     * 归一后完全相同得 1，概念树相关得 0.5/0.25，无关得 0；天然落在 0..1。
     */
    private static double dice(List<String> a, List<String> b) {
        Set<String> ca = canonical(a);
        Set<String> cb = canonical(b);
        if (ca.isEmpty() && cb.isEmpty()) return 0;
        double sum = 0;
        for (String x : ca) sum += bestMatch(x, cb);
        for (String y : cb) sum += bestMatch(y, ca);
        return Math.min(1.0, sum / (ca.size() + cb.size()));
    }

    /**
     * 想找命中率 =（我想找∩对方真实 + 对方想找∩我真实）的语义相似度之和 ÷ 双方想找标签并集数。
     * 用并集而非双向平均：只有一方填了想找时不打对折，没填不该惩罚。
     */
    private static double wantSimilarity(List<String> myWants, Set<String> otherTraits,
                                         List<String> otherWants, Set<String> myTraits) {
        Set<String> a = canonical(myWants);
        Set<String> b = canonical(otherWants);
        Set<String> union = new HashSet<>(a);
        union.addAll(b);
        if (union.isEmpty()) return 0;
        double sum = 0;
        for (String w : a) sum += bestMatch(w, otherTraits);
        for (String w : b) sum += bestMatch(w, myTraits);
        return Math.min(1.0, sum / union.size());
    }

    private static double bestMatch(String tag, Set<String> others) {
        double best = 0;
        for (String o : others) best = Math.max(best, TagSemantics.similarity(tag, o));
        return best;
    }

    /** 我方有多少个标签在对方集合里找到语义匹配（similarity > 0），用于「N 项」展示。 */
    private static int countMatched(List<String> mine, Set<String> theirs) {
        Set<String> cm = canonical(mine);
        int n = 0;
        for (String t : cm) if (bestMatch(t, theirs) > 0) n++;
        return n;
    }

    private static int countMatched(List<String> mine, List<String> theirs) {
        return countMatched(mine, canonical(theirs));
    }

    /** 雷点命中：归一后精确相等才算（禁止用 similarity，防「篮球 vs 球类」误杀）。 */
    private static List<String> tabooHits(List<String> taboos, Set<String> traitsCanonical) {
        List<String> hits = new ArrayList<>();
        if (taboos == null) return hits;
        for (String t : taboos) {
            String c = TagSemantics.canonical(t);
            if (!c.isEmpty() && traitsCanonical.contains(c) && !hits.contains(c)) hits.add(c);
        }
        return hits;
    }

    private static boolean hasData(List<String> a, List<String> b) {
        return !canonical(a).isEmpty() || !canonical(b).isEmpty();
    }

    private static boolean hasData(List<String> a) {
        return !canonical(a).isEmpty();
    }

    private static Set<String> canonical(List<String> tags) {
        Set<String> result = new HashSet<>();
        if (tags == null) return result;
        for (String t : tags) {
            String c = TagSemantics.canonical(t);
            if (!c.isEmpty()) result.add(c);
        }
        return result;
    }

    private static Set<String> canonical(Set<String> tags) {
        Set<String> result = new HashSet<>();
        if (tags == null) return result;
        for (String t : tags) {
            String c = TagSemantics.canonical(t);
            if (!c.isEmpty()) result.add(c);
        }
        return result;
    }

    private static Set<String> all(List<String>... groups) {
        Set<String> result = new HashSet<>();
        for (List<String> group : groups) {
            if (group != null) result.addAll(group);
        }
        return result;
    }
}
