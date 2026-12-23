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
 *   - 距离便利度 = distanceBonus / 10
 * 权重 兴趣 0.45 / 想找 0.40 / 距离 0.15，合计 1。
 * 原「技能」维度随画像「活动偏好」栏一并移除：活动归类并入「我喜欢」，
 * 本次活动偏好由匹配时选择的分类（ScenePreference）承担，避免三栏语义重复。
 * 某维度双方都无数据时从分母剔除（不惩罚"没填"）；全部无数据得 0。
 *
 * 标签语义两层（TagSemantics）：
 *   1. canonical 同义归一：「打篮球」「蓝球」→「篮球」，写法差异不算分歧；
 *   2. concept 层级部分相似：「篮球」vs「球类」=0.5、「篮球」vs「跑步」=0.25。
 * 正向维度用两层；雷点按精确归一或等价词族命中，不套概念树，避免「雷点篮球 vs 球类」误杀。
 *
 * 计分去重：同一用户在兴趣 / 想找里填的规范词只算一次，避免把
 * 「喜欢篮球」「想找篮球搭子」重复计成两份相似度。
 *
 * 雷点软扣分（不再一票否决）：命中雷点按条扣分，其余维度照常计分；
 * 分数不为 0，但 compatible=false 仍用于前端「雷点冲突」提示与排序沉底。
 *
 * 雷点作用域：活动类雷点（吃辣/篮球/电影等）只在「共同活动域」内生效——
 * 当双方明确想找同一活动、共同兴趣同属一类，或本次选择了对应场景时，
 * 若雷点属于另一个活动类目（如约篮球但雷点吃辣），认定与约伴无关，不扣分；
 * 没有明确共同活动域时保守生效。人级雷点（烟味/迟到等）与未知词全局生效。
 *
 * 真实属性 = 兴趣；想找 / 雷点都只是意愿，不代表本人就是那样。
 * 情绪 / 24h 状态不进算法；无外部依赖，便于单元测试。
 */
public final class MatchScorer {

    private MatchScorer() {}

    private static final double W_INTEREST = 0.45;
    private static final double W_WANT = 0.40;
    private static final double W_DISTANCE = 0.15;
    /** 每条雷点冲突扣 15 分，多条累加，下限 0；不再强制归零。 */
    private static final int TABOO_PENALTY = 15;

    /** 计算契合度并返回可展示的维度拆解（推荐理由 #15 的数据源）；未指定活动场景。 */
    public static ScoreBreakdown score(List<String> myInterests, List<String> myTaboos, List<String> myWants,
                                       List<String> otherInterests, List<String> otherTaboos, List<String> otherWants,
                                       Double distanceKm) {
        return score(myInterests, myTaboos, myWants, otherInterests, otherTaboos, otherWants, distanceKm, null);
    }

    /** 计算契合度；scene 为本次选择的活动偏好（运动/学习/美食/娱乐），用于判定活动类雷点是否相关。 */
    public static ScoreBreakdown score(List<String> myInterests, List<String> myTaboos, List<String> myWants,
                                       List<String> otherInterests, List<String> otherTaboos, List<String> otherWants,
                                       Double distanceKm, String scene) {
        // 真实属性 = 兴趣；想找 / 雷点都只是意愿，不代表本人就是那样。
        Set<String> myTraits = canonical(myInterests);
        Set<String> otherTraits = canonical(otherInterests);

        // 计分去重：同一规范词只归属一个维度（兴趣优先 > 想找），
        // 避免「喜欢篮球 / 想找篮球搭子」被重复计成两份。
        List<String> myInterestTags = List.copyOf(myTraits);
        List<String> otherInterestTags = List.copyOf(otherTraits);
        List<String> myWantTags = dedupWants(myTraits, myWants);
        List<String> otherWantTags = dedupWants(otherTraits, otherWants);

        // 共同活动域：本次场景 + 双方「想找」交集 + 双方共同兴趣所属类目。
        // 只有存在明确共同活动域时，才允许豁免无关的活动类雷点。
        Set<TagSemantics.Domain> sharedDomains = sharedActivityDomains(
                myWants, otherWants, myTraits, otherTraits, scene);

        // 雷点冲突只与「真实属性＝兴趣」比对（含等价词族与复合短语），不套概念层级；
        // 活动类雷点若与共同活动域无关，则不构成冲突。
        List<String> blockedByMe = tabooHits(myTaboos, otherInterests, sharedDomains);
        List<String> blockedByOther = tabooHits(otherTaboos, myInterests, sharedDomains);
        int tabooHits = blockedByMe.size() + blockedByOther.size();

        ScoreBreakdown b = new ScoreBreakdown();
        // 展示字段保持「项数」语义（前端显示「N 项」），语义匹配上的才算一项。
        b.setSharedInterests(countMatched(myInterestTags, otherInterestTags));
        b.setWantHits(countMatched(myWantTags, otherTraits) + countMatched(otherWantTags, myTraits));
        b.setTabooHits(tabooHits);
        b.setDistanceKm(distanceKm);
        b.setDistanceBonus(distanceBonus(distanceKm));

        // 雷点软扣分：命中不再归零，但要标记风险并附命中原因。
        if (tabooHits > 0) {
            List<String> blocked = new ArrayList<>();
            blocked.addAll(blockedByMe);
            blocked.addAll(blockedByOther);
            b.setBlockedTags(blocked);
            b.setCompatible(false);
        }

        // 各维度算相似度（0..1），无数据维度不进分母。
        double weighted = 0;
        double weightUsed = 0;

        double interestSim = dice(myInterestTags, otherInterestTags);
        if (hasData(myInterestTags, otherInterestTags)) {
            weighted += W_INTEREST * interestSim;
            weightUsed += W_INTEREST;
        }

        double wantSim = wantSimilarity(myWantTags, otherTraits, otherWantTags, myTraits);
        if (hasData(myWantTags) || hasData(otherWantTags)) {
            weighted += W_WANT * wantSim;
            weightUsed += W_WANT;
        }

        if (distanceKm != null) {
            weighted += W_DISTANCE * (distanceBonus(distanceKm) / 10.0);
            weightUsed += W_DISTANCE;
        }

        int score = weightUsed == 0 ? 0 : (int) Math.round(100 * weighted / weightUsed);
        score = Math.max(0, score - Math.min(100, tabooHits * TABOO_PENALTY));
        b.setScore(Math.max(0, Math.min(100, score)));
        return b;
    }

    // ---------- 计分去重：同一规范词只在一个维度计一次 ----------

    private static List<String> dedupWants(Set<String> traits, List<String> wants) {
        if (wants == null) return List.of();
        return wants.stream().map(TagSemantics::canonicalActivity)
                .filter(tag -> !tag.isEmpty() && !traits.contains(tag))
                .distinct().toList();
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

    /** 共同活动域：本次场景 + 双方「想找」的类目交集 + 双方共同兴趣的类目交集。 */
    private static Set<TagSemantics.Domain> sharedActivityDomains(List<String> myWants, List<String> otherWants,
                                                                 Set<String> myTraits, Set<String> otherTraits,
                                                                 String scene) {
        Set<TagSemantics.Domain> shared = new HashSet<>();
        TagSemantics.Domain sceneDomain = TagSemantics.domainOfScene(scene);
        if (sceneDomain.isActivity()) shared.add(sceneDomain);

        Set<TagSemantics.Domain> myWantDomains = activityDomains(activityNames(myWants));
        Set<TagSemantics.Domain> otherWantDomains = activityDomains(activityNames(otherWants));
        myWantDomains.retainAll(otherWantDomains);
        shared.addAll(myWantDomains);

        Set<TagSemantics.Domain> myTraitDomains = activityDomains(myTraits);
        Set<TagSemantics.Domain> otherTraitDomains = activityDomains(otherTraits);
        myTraitDomains.retainAll(otherTraitDomains);
        shared.addAll(myTraitDomains);
        return shared;
    }

    private static List<String> activityNames(List<String> wants) {
        if (wants == null) return List.of();
        return wants.stream().map(TagSemantics::canonicalActivity).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private static Set<TagSemantics.Domain> activityDomains(Iterable<String> tags) {
        Set<TagSemantics.Domain> domains = new HashSet<>();
        for (String tag : tags) {
            TagSemantics.Domain d = TagSemantics.domain(tag);
            if (d.isActivity()) domains.add(d);
        }
        return domains;
    }

    /**
     * 雷点命中：归一精确相等或等价词族命中（禁止用 similarity，防「篮球 vs 球类」误杀）。
     * 若存在明确共同活动域，且该雷点属活动类但与共同活动域无关（如约篮球、雷点吃辣），则豁免。
     */
    private static List<String> tabooHits(List<String> taboos, List<String> otherInterests,
                                          Set<TagSemantics.Domain> sharedDomains) {
        List<String> hits = new ArrayList<>();
        if (taboos == null || otherInterests == null) return hits;
        for (String t : taboos) {
            String c = TagSemantics.canonical(t);
            if (c.isEmpty() || hits.contains(c)) continue;
            TagSemantics.Domain d = TagSemantics.domain(c);
            if (d.isActivity() && !sharedDomains.isEmpty() && !sharedDomains.contains(d)) continue;
            for (String trait : otherInterests) {
                if (TagSemantics.matchesTaboo(c, trait)) {
                    hits.add(c);
                    break;
                }
            }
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
}
