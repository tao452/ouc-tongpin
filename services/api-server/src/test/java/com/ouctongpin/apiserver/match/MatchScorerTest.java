package com.ouctongpin.apiserver.match;

import com.ouctongpin.apiserver.match.dto.ScoreBreakdown;
import com.ouctongpin.apiserver.match.service.MatchScorer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 纯算法单测：验证稳定标签加减分与距离口径，情绪 / 状态不参与。 */
class MatchScorerTest {

    private static ScoreBreakdown score(List<String> mi, List<String> ms, List<String> mt, List<String> mw,
                                        List<String> oi, List<String> os, List<String> ot, List<String> ow,
                                        Double km) {
        return MatchScorer.score(mi, ms, mt, mw, oi, os, ot, ow, km);
    }

    @Test void emptyProfilesGiveConservativeBaseScore() {
        ScoreBreakdown b = score(List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), null);
        assertEquals(40, b.getScore());
        assertEquals(0, b.getDistanceBonus());
    }

    @Test void sharedInterestsAddPoints() {
        ScoreBreakdown b = score(List.of("篮球", "电影"), List.of(), List.of(), List.of(),
                List.of("篮球", "电影"), List.of(), List.of(), List.of(), null);
        assertEquals(40 + 2 * 12, b.getScore());
        assertEquals(2, b.getSharedInterests());
    }

    @Test void wantMatchesAddPoints() {
        // 我想找「篮球」，对方兴趣含篮球 -> +10；对方想找「电影」，我兴趣含电影 -> +10
        ScoreBreakdown b = score(List.of("电影"), List.of(), List.of(), List.of("篮球"),
                List.of("篮球"), List.of(), List.of(), List.of("电影"), null);
        assertEquals(40 + 20, b.getScore());
        assertEquals(2, b.getWantHits());
    }

    @Test void tabooConflictSubtractsPoints() {
        // 我的雷点「烟味」命中对方标签；对方雷点「熬夜」命中我标签 -> -30
        ScoreBreakdown b = score(List.of("熬夜"), List.of(), List.of("烟味"), List.of(),
                List.of("烟味"), List.of(), List.of("熬夜"), List.of(), null);
        assertEquals(10, b.getScore()); // 40 - 2*15 = 10
        assertEquals(2, b.getTabooHits());
    }

    @Test void distanceBonusDecaysAndFloorIsZero() {
        assertEquals(10, MatchScorer.distanceBonus(3.0));
        assertEquals(10, MatchScorer.distanceBonus(5.0));
        assertEquals(8, MatchScorer.distanceBonus(6.0));
        assertEquals(0, MatchScorer.distanceBonus(100.0));
        assertEquals(0, MatchScorer.distanceBonus(null));
    }

    @Test void scoreIsClampedToZeroAndHundred() {
        ScoreBreakdown low = score(List.of(), List.of(), List.of("A", "B", "C", "D", "E"), List.of(),
                List.of("A", "B", "C", "D", "E"), List.of(), List.of(), List.of(), null);
        assertEquals(0, low.getScore());

        ScoreBreakdown high = score(List.of("a","b","c","d","e"), List.of("a","b","c","d","e"),
                List.of(), List.of("a","b","c","d","e"),
                List.of("a","b","c","d","e"), List.of("a","b","c","d","e"), List.of(), List.of(), 1.0);
        assertEquals(100, high.getScore());
    }
}
