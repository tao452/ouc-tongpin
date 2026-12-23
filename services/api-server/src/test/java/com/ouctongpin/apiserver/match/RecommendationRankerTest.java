package com.ouctongpin.apiserver.match;

import com.ouctongpin.apiserver.match.dto.RecommendationItem;
import com.ouctongpin.apiserver.match.service.RecommendationRanker;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 推荐层与匹配层的职责分离：推荐只改排序，不篡改展示契合度；雷点冲突永远沉底。 */
class RecommendationRankerTest {

    private static RecommendationItem item(long id, int score, boolean compatible, List<String> interests) {
        RecommendationItem item = new RecommendationItem();
        item.setUserId(id);
        item.setScore(score);
        item.setProfileScore(score);
        item.setCompatible(compatible);
        item.setInterestTags(interests);
        return item;
    }

    @Test void creditAdjustsOrderWithoutChangingDisplayedScore() {
        // 匹配分差 5，高信用（95 -> +3）与低信用（60 -> -4）拉开排序
        RecommendationItem steady = item(1, 50, true, List.of("阅读"));
        RecommendationItem flaky = item(2, 55, true, List.of("阅读"));
        List<RecommendationItem> ranked = RecommendationRanker.rank(
                List.of(flaky, steady), Map.of(1L, 95, 2L, 60), "2026-12-23");

        assertEquals(1L, ranked.get(0).getUserId(), "履约信用应在相近契合度下决定先后");
        assertEquals(55, flaky.getScore(), "推荐分发信号不得改写展示契合度");
        assertEquals(50, steady.getScore());
        assertEquals(55, flaky.getProfileScore());
        assertNotNull(ranked.get(0).getRankScore());
    }

    @Test void diversityPenaltyAvoidsSameInterestCluster() {
        // 三个同标签高分候选 vs 一个不同标签、分低 4 分的候选
        RecommendationItem a = item(1, 80, true, List.of("篮球", "跑步"));
        RecommendationItem b = item(2, 79, true, List.of("篮球", "跑步"));
        RecommendationItem c = item(3, 78, true, List.of("篮球", "跑步"));
        RecommendationItem d = item(4, 76, true, List.of("电影", "摄影"));

        List<RecommendationItem> ranked = RecommendationRanker.rank(
                List.of(a, b, c, d), Map.of(), "2026-12-23");
        // 第一个必是最高分 A；第二个因多样性扣 6 分，不同标签的 D 反超同标签的 B/C
        assertEquals(1L, ranked.get(0).getUserId());
        assertTrue(ranked.indexOf(d) < ranked.indexOf(b), "同标签扎堆应被多样性打散");
        assertTrue(ranked.indexOf(d) < ranked.indexOf(c));
    }

    @Test void compatibleFalseAlwaysSinksRegardlessOfCreditOrFreshness() {
        RecommendationItem blocked = item(1, 100, false, List.of("篮球"));
        RecommendationItem normal = item(2, 10, true, List.of("阅读"));
        List<RecommendationItem> ranked = RecommendationRanker.rank(
                List.of(blocked, normal), Map.of(1L, 100), "2026-12-23");

        assertEquals(2L, ranked.get(0).getUserId(), "雷点冲突者永不越过正常候选人");
        assertEquals(1L, ranked.get(1).getUserId());
        assertEquals(100, blocked.getRankScore(), "冲突者不叠加分发信号");
    }

    @Test void freshnessIsStablePerDayAndRotatesAcrossDays() {
        RecommendationItem a = item(10, 60, true, List.of("篮球"));
        RecommendationItem b = item(11, 60, true, List.of("篮球"));
        List<RecommendationItem> sameDay1 = RecommendationRanker.rank(List.of(a, b), Map.of(), "2026-12-23");
        List<RecommendationItem> sameDay2 = RecommendationRanker.rank(List.of(a, b), Map.of(), "2026-12-23");
        assertEquals(ids(sameDay1), ids(sameDay2), "同一天必须稳定，不能随机");

        Set<List<Long>> orders = new HashSet<>();
        for (int day = 1; day <= 20; day++) {
            orders.add(ids(RecommendationRanker.rank(List.of(a, b), Map.of(), "2026-12-" + day)));
        }
        assertTrue(orders.size() > 1, "跨天应轮换首屏顺序，避免永远是同一批人");
        for (RecommendationItem item : List.of(a, b)) assertEquals(60, item.getScore());
    }

    @Test void rankAcceptsEmptyPoolAndMissingCreditMap() {
        assertTrue(RecommendationRanker.rank(List.of(), null, null).isEmpty());
        RecommendationItem only = item(7, 42, true, null);
        List<RecommendationItem> ranked = RecommendationRanker.rank(List.of(only), null, null);
        assertEquals(1, ranked.size());
        assertEquals(42, only.getRankScore());
    }

    private static List<Long> ids(List<RecommendationItem> items) {
        List<Long> result = new ArrayList<>();

        for (RecommendationItem item : items) result.add(item.getUserId());
        return result;
    }
}
