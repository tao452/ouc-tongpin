package com.ouctongpin.apiserver.match.service;

import com.ouctongpin.apiserver.match.dto.RecommendationItem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 推荐层：回答「今天先把谁推给我」，与匹配层职责分离。
 *
 * <p>匹配层 {@link MatchScorer} 回答「我和这个人合不合」，输出稳定的画像契合度
 * （{@code profileScore} / {@code score}）和雷点结论；本类只决定推荐流的<strong>排序</strong>，
 * 不改写这些展示分数，避免把信用、多样性、新鲜度等分发信号伪装成「同频度」。
 *
 * <p>三个排序信号（均为确定性函数，同样输入必得同样顺序，便于回归与答辩解释）：
 * <ol>
 *   <li><b>信用/履约</b>：读 {@code user_credit.score}（默认 80），相对基准
 *       {@code round((credit-80)*0.2)}，钳制 [-16, +4]；履约记录差的人降权，好的人小幅提前。</li>
 *   <li><b>多样性打散</b>：贪心选取时，与已选候选人兴趣规范词重合度高的降权
 *       （交集占比 &gt; 50% 扣 6，有交集扣 3），避免首屏全是同一类标签。</li>
 *   <li><b>新鲜度轮播</b>：按 {@code userId} 与日期种子做稳定哈希 [-2, +2] 扰动，
 *       同一天顺序稳定、跨天轮换，避免每天首屏固定同一批人。</li>
 * </ol>
 *
 * <p>硬边界：雷点命中（{@code compatible=false}）永远沉底，任何加分都不会让它越过正常候选人。
 */
public final class RecommendationRanker {

    /** 无信用记录时的基准分，与 user_credit 表默认值一致。 */
    public static final int DEFAULT_CREDIT = 80;

    private RecommendationRanker() {}

    /**
     * 按推荐层信号重排候选并返回顺序；同时把每个候选的推荐层排序分写入 {@code rankScore}。
     * 入参 pool 的元素会被设置 rankScore，顺序本身不原地修改。
     */
    public static List<RecommendationItem> rank(List<RecommendationItem> pool,
                                                Map<Long, Integer> creditByUser,
                                                String daySeed) {
        List<RecommendationItem> normal = new ArrayList<>();
        List<RecommendationItem> blocked = new ArrayList<>();
        for (RecommendationItem item : pool) {
            if (Boolean.FALSE.equals(item.getCompatible())) blocked.add(item);
            else normal.add(item);
        }
        // 雷点冲突者的排序分仍等于其展示分，不叠加分发信号，保证沉底且可解释。
        for (RecommendationItem item : blocked) {
            item.setRankScore(item.getScore() == null ? 0 : item.getScore());
        }
        blocked.sort(Comparator.comparingInt(RecommendationItem::getRankScore).reversed()
                .thenComparing(RecommendationItem::getUserId));

        String seed = daySeed == null ? "" : daySeed;
        Map<Long, Integer> credits = creditByUser == null ? Map.of() : creditByUser;
        Set<String> picked = new HashSet<>();
        List<RecommendationItem> remaining = new ArrayList<>(normal);
        List<RecommendationItem> ordered = new ArrayList<>();

        while (!remaining.isEmpty()) {
            RecommendationItem best = null;
            int bestRank = Integer.MIN_VALUE;
            for (RecommendationItem item : remaining) {
                int rank = rankOf(item, credits, seed, picked);
                if (best == null || rank > bestRank
                        || (rank == bestRank && item.getUserId() < best.getUserId())) {
                    best = item;
                    bestRank = rank;
                }
            }
            itemRankScore(best, bestRank);
            ordered.add(best);
            remaining.remove(best);
            picked.addAll(canonicalTags(best.getInterestTags()));
        }
        ordered.addAll(blocked);
        return ordered;
    }

    /** 计算单个候选在当前已选集合下的推荐层排序分。 */
    public static int rankOf(RecommendationItem item, Map<Long, Integer> creditByUser,
                             String daySeed, Set<String> pickedTags) {
        int base = item.getScore() == null ? 0 : item.getScore();
        int credit = creditByUser.getOrDefault(item.getUserId(), DEFAULT_CREDIT);
        int creditBonus = clamp((credit - DEFAULT_CREDIT) * 20 / 100, -16, 4);
        int diversityPenalty = overlapPenalty(item.getInterestTags(), pickedTags);
        int freshnessBonus = freshness(item.getUserId(), daySeed);
        return base + creditBonus - diversityPenalty + freshnessBonus;
    }

    private static void itemRankScore(RecommendationItem item, int rankScore) {
        item.setRankScore(rankScore);
    }

    /** 与已选兴趣重合度越高，降权越多；TagSemantics.canonical 保证同义词按同一口径比较。 */
    private static int overlapPenalty(List<String> tags, Set<String> picked) {
        if (picked.isEmpty() || tags == null || tags.isEmpty()) return 0;
        Set<String> canonical = canonicalTags(tags);
        if (canonical.isEmpty()) return 0;
        int overlap = 0;
        for (String tag : canonical) if (picked.contains(tag)) overlap++;
        double ratio = (double) overlap / canonical.size();
        if (ratio > 0.5) return 6;
        return overlap > 0 ? 3 : 0;
    }

    private static Set<String> canonicalTags(List<String> tags) {
        Set<String> result = new HashSet<>();
        if (tags == null) return result;
        for (String tag : tags) {
            String c = TagSemantics.canonical(tag);
            if (!c.isEmpty()) result.add(c);
        }
        return result;
    }

    /** 同日稳定、跨日轮换的 ±2 分扰动，避免「每天推同一批」又不引入随机性。 */
    private static int freshness(Long userId, String daySeed) {
        if (userId == null) return 0;
        long seed = daySeed == null ? 0L : daySeed.hashCode();
        return Math.floorMod(Long.hashCode(userId * 31L ^ seed), 5) - 2;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
