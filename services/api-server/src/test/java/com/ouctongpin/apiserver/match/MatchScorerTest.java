package com.ouctongpin.apiserver.match;

import com.ouctongpin.apiserver.match.dto.ScoreBreakdown;
import com.ouctongpin.apiserver.match.service.MatchScorer;
import com.ouctongpin.apiserver.match.service.TagSemantics;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 纯算法单测：比例制契合度、标签语义匹配、雷点软扣分与距离口径，情绪/状态不参与。 */
class MatchScorerTest {

    private static ScoreBreakdown score(List<String> mi, List<String> mt, List<String> mw,
                                        List<String> oi, List<String> ot, List<String> ow,
                                        Double km) {
        return MatchScorer.score(mi, mt, mw, oi, ot, ow, km);
    }

    private static ScoreBreakdown score(List<String> mi, List<String> mt, List<String> mw,
                                        List<String> oi, List<String> ot, List<String> ow,
                                        Double km, String scene) {
        return MatchScorer.score(mi, mt, mw, oi, ot, ow, km, scene);
    }

    @Test void emptyProfilesGiveZeroScore() {
        ScoreBreakdown b = score(List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), null);
        assertEquals(0, b.getScore());
        assertTrue(b.isCompatible());
        assertEquals(0, b.getDistanceBonus());
    }

    @Test void singleFullySharedDimensionGivesFullMarks() {
        ScoreBreakdown b = score(List.of("篮球"), List.of(), List.of(),
                List.of("篮球"), List.of(), List.of(), null);
        assertEquals(100, b.getScore());
        assertEquals(1, b.getSharedInterests());
    }

    @Test void partialOverlapIsScoredByRatioNotCount() {
        // 我 1 个兴趣「篮球」，对方 4 个：篮球精确 1，跑步/游泳同属运动各 0.25，电影 0。
        // 加权 Dice = (1 + 1 + 0.25 + 0.25)/(1+4) = 0.5 -> 50（层级关联被计入）。
        ScoreBreakdown b = score(List.of("篮球"), List.of(), List.of(),
                List.of("篮球", "电影", "跑步", "游泳"), List.of(), List.of(), null);
        assertEquals(50, b.getScore());
    }

    @Test void extraSharedTagsDoNotBreakTheHundredCeiling() {
        List<String> tags = List.of("a", "b", "c", "d", "e", "f", "g", "h");
        ScoreBreakdown b = score(tags, List.of(), tags,
                tags, List.of(), tags, 1.0);
        assertEquals(100, b.getScore());
        assertTrue(b.isCompatible());
    }

    @Test void wantMatchesOnlyAgainstRealTraits() {
        ScoreBreakdown b = score(List.of("电影"), List.of(), List.of("篮球"),
                List.of("篮球"), List.of(), List.of("电影"), null);
        // 兴趣 0（电影 vs 篮球）+ 想找 1.0（双向命中）→ (0.40×1)/(0.45+0.40)=47。
        assertEquals(47, b.getScore());
        assertEquals(2, b.getWantHits());
    }

    @Test void mutualWantsAreNotCountedAsCompatibility() {
        ScoreBreakdown b = score(List.of(), List.of(), List.of("篮球"),
                List.of(), List.of(), List.of("篮球"), null);
        assertEquals(0, b.getScore());
        assertEquals(0, b.getWantHits());
    }

    @Test void tabooHitIsSoftPenaltyNotHardVeto() {
        // 兴趣 Dice = (1+1+1+1+0)/(2+3) = 0.8 -> 80；雷点命中 1 条扣 15 -> 65，不再归零。
        ScoreBreakdown b = score(List.of("篮球", "电影"), List.of("烟味"), List.of(),
                List.of("篮球", "电影", "烟味"), List.of(), List.of(), null);
        assertEquals(65, b.getScore());
        assertFalse(b.isCompatible());
        assertEquals(1, b.getTabooHits());
        assertTrue(b.getBlockedTags().contains("烟味"));
    }

    @Test void duplicateTagAcrossGroupsCountsOnce() {
        // 我 兴趣[篮球] 想找[篮球,跑步]；对方 兴趣[篮球]。
        // 去重后想找只剩[跑步]：兴趣 1.0×0.45 + 想找 0.25×0.40，除以 0.85 -> 65。
        // 不去重时想找会重复算篮球 -> 83，故本例可守住「同一概念只计一次」。
        ScoreBreakdown b = score(List.of("篮球"), List.of(), List.of("篮球", "跑步"),
                List.of("篮球"), List.of(), List.of(), null);
        assertEquals(65, b.getScore());
    }

    @Test void partnerSuffixCannotTurnAnInterestIntoAnExtraScoringDimension() {
        ScoreBreakdown b = score(List.of("篮球"), List.of(), List.of("打篮球搭子"),
                List.of("蓝球"), List.of(), List.of("篮球搭子"), null);
        assertEquals(100, b.getScore());
        assertEquals(1, b.getSharedInterests());
        assertEquals(0, b.getWantHits());
    }

    @Test void partnerSuffixMatchesRealInterestsWithoutCreatingTabooHits() {
        ScoreBreakdown b = score(List.of("电影"), List.of("篮球"), List.of("打篮球搭子"),
                List.of("篮球"), List.of("篮球"), List.of("看电影搭子"), null);
        assertEquals(2, b.getWantHits());
        assertEquals(1, b.getTabooHits());
        assertEquals(32, b.getScore()); // 双向想找命中 47 分，只有对方兴趣触发一条雷点。
    }

    @Test void activityMergedIntoInterestCountsOnce() {
        // 活动归类并入「我喜欢」：篮球与打篮球归一后是同一个词，只算一项、不额外加分。
        ScoreBreakdown b = score(List.of("篮球", "打篮球"), List.of(), List.of(),
                List.of("篮球"), List.of(), List.of(), null);
        assertEquals(100, b.getScore());
        assertEquals(1, b.getSharedInterests());
    }

    @Test void tabooOnlyChecksRealTraitsNotWants() {
        ScoreBreakdown b = score(List.of(), List.of("烟味"), List.of("烟味"),
                List.of(), List.of(), List.of(), null);
        assertTrue(b.isCompatible());
        assertEquals(0, b.getTabooHits());
        ScoreBreakdown c = score(List.of(), List.of("烟味"), List.of(),
                List.of(), List.of(), List.of("烟味"), null);
        assertTrue(c.isCompatible());
        assertEquals(0, c.getTabooHits());
    }

    @Test void distanceBonusDecaysAndFloorIsZero() {
        assertEquals(10, MatchScorer.distanceBonus(3.0));
        assertEquals(10, MatchScorer.distanceBonus(5.0));
        assertEquals(8, MatchScorer.distanceBonus(6.0));
        assertEquals(0, MatchScorer.distanceBonus(100.0));
        assertEquals(0, MatchScorer.distanceBonus(null));
    }

    @Test void scoreStaysWithinZeroAndHundred() {
        ScoreBreakdown high = score(List.of("a","b","c","d","e"), List.of(),
                List.of("a","b","c","d","e"),
                List.of("a","b","c","d","e"), List.of(), List.of("a","b","c","d","e"), 1.0);
        assertEquals(100, high.getScore());
        assertTrue(high.isCompatible());

        // 我雷点A、对方兴趣A：兴趣相似度0 + 距离满分 -> 基础25，扣15 -> 10，不再归零。
        ScoreBreakdown veto = score(List.of(), List.of("A"), List.of(),
                List.of("A"), List.of(), List.of(), 1.0);
        assertEquals(10, veto.getScore());
        assertFalse(veto.isCompatible());
    }

    // ---------- 标签语义匹配：同义归一 ----------

    @Test void synonymsNormalizeToSameTag() {
        assertEquals("篮球", TagSemantics.canonical("打篮球"));
        assertEquals("篮球", TagSemantics.canonical(" 蓝球 "));
        assertEquals("追剧", TagSemantics.canonical("看剧"));
        // 「打篮球」与「篮球」算同一个兴趣 → 100 分，不是 0。
        ScoreBreakdown b = score(List.of("打篮球"), List.of(), List.of(),
                List.of("篮球"), List.of(), List.of(), null);
        assertEquals(100, b.getScore());
        assertEquals(1, b.getSharedInterests());
    }

    // ---------- 标签语义匹配：概念树部分相似 ----------

    @Test void conceptHierarchyGivesPartialCredit() {
        assertEquals(1.0, TagSemantics.similarity("篮球", "篮球"));
        assertEquals(0.5, TagSemantics.similarity("篮球", "球类"));
        assertEquals(0.5, TagSemantics.similarity("篮球", "足球"));
        assertEquals(0.25, TagSemantics.similarity("篮球", "跑步"));
        assertEquals(0, TagSemantics.similarity("篮球", "电影"));
        assertEquals(0, TagSemantics.similarity("篮球", "冷门词"));
        // 篮球 vs 球类：兴趣相似度 0.5，只有兴趣维度参与 → 50 分。
        ScoreBreakdown b = score(List.of("篮球"), List.of(), List.of(),
                List.of("球类"), List.of(), List.of(), null);
        assertEquals(50, b.getScore());
        assertEquals(1, b.getSharedInterests());
    }

    @Test void hierarchyNeverTurnsIntoFullMatch() {
        // 兄弟词不算完全相同：篮球 vs 足球 只有 50，不能拿到满分。
        ScoreBreakdown b = score(List.of("篮球"), List.of(), List.of(),
                List.of("足球"), List.of(), List.of(), null);
        assertEquals(50, b.getScore());
    }

    // ---------- 雷点只用精确归一，禁止层级误杀 ----------

    @Test void tabooUsesExactCanonicalNotHierarchy() {
        // 雷点「篮球」vs 对方「球类」：层级相关但不是同一个词，不得一票否决。
        ScoreBreakdown b = score(List.of("电影"), List.of("篮球"), List.of(),
                List.of("球类"), List.of(), List.of(), null);
        assertTrue(b.isCompatible());
        assertEquals(0, b.getTabooHits());
        // 雷点「篮球」vs 对方「打篮球」：归一后同一个词，必须标记冲突。
        ScoreBreakdown c = score(List.of("电影"), List.of("篮球"), List.of(),
                List.of("打篮球"), List.of(), List.of(), null);
        assertFalse(c.isCompatible());
        assertEquals(1, c.getTabooHits());
        assertTrue(c.getBlockedTags().contains("篮球"));
    }

    // ---------- 活动类雷点只在共同活动域内生效 ----------

    @Test void tagDomainsClassifyActivityAndLifestyle() {
        assertEquals(TagSemantics.Domain.FOOD, TagSemantics.domain("吃辣"));
        assertEquals(TagSemantics.Domain.SPORT, TagSemantics.domain("打篮球"));
        assertEquals(TagSemantics.Domain.ENTERTAINMENT, TagSemantics.domain("看电影"));
        assertEquals(TagSemantics.Domain.STUDY, TagSemantics.domain("自习"));
        assertEquals(TagSemantics.Domain.LIFESTYLE, TagSemantics.domain("烟味"));
        assertEquals(TagSemantics.Domain.LIFESTYLE, TagSemantics.domain("放鸽子"));
        assertEquals(TagSemantics.Domain.UNKNOWN, TagSemantics.domain("冷门词"));
        assertEquals(TagSemantics.Domain.SPORT, TagSemantics.domainOfScene("运动"));
        assertEquals(TagSemantics.Domain.UNKNOWN, TagSemantics.domainOfScene("其他"));
    }

    @Test void unrelatedActivityTabooIsExemptWhenBothWantSameActivity() {
        // 我想找篮球搭子、雷点吃辣；对方也想找篮球搭子、喜欢吃辣。
        // 共同活动域=运动，吃辣属美食且与约球无关 -> 不扣 15、不沉底。
        ScoreBreakdown b = score(List.of("跑步"), List.of("吃辣"), List.of("打篮球搭子"),
                List.of("吃辣"), List.of(), List.of("打篮球搭子"), null);
        assertEquals(0, b.getTabooHits());
        assertTrue(b.isCompatible());
        assertTrue(b.getBlockedTags().isEmpty());
    }

    @Test void sameDomainTabooStillPenalizesWhenSceneMatches() {
        // 同一组画像改选「美食」：共同活动域=美食，雷点吃辣同域 -> 仍扣 15。
        ScoreBreakdown b = score(List.of("跑步"), List.of("吃辣"), List.of("打篮球搭子"),
                List.of("吃辣"), List.of(), List.of("打篮球搭子"), null, "美食");
        assertEquals(1, b.getTabooHits());
        assertFalse(b.isCompatible());
        assertTrue(b.getBlockedTags().contains("吃辣"));
    }

    @Test void lifestyleTabooAlwaysPenalizesRegardlessOfSharedActivity() {
        // 人级雷点（烟味）不受共同运动活动豁免，仍是全局排雷。
        ScoreBreakdown b = score(List.of("跑步"), List.of("烟味"), List.of("打篮球搭子"),
                List.of("吃辣", "烟味"), List.of(), List.of("打篮球搭子"), null);
        assertEquals(1, b.getTabooHits());
        assertFalse(b.isCompatible());
        assertTrue(b.getBlockedTags().contains("烟味"));
    }

    @Test void activityTabooConservativelyAppliesWithoutSharedActivityDomain() {
        // 没有明确共同活动域时，活动类雷点仍保守生效（避免误放行）。
        ScoreBreakdown b = score(List.of("跑步"), List.of("吃辣"), List.of(),
                List.of("吃辣"), List.of(), List.of(), null);
        assertEquals(1, b.getTabooHits());
        assertFalse(b.isCompatible());
    }

    @Test void sceneDomainKeepsSameDomainActivityTaboo() {
        // 选「运动」且雷点「篮球」命中对方兴趣：同域扣 15（67 - 15 = 52）。
        ScoreBreakdown b = score(List.of("电影"), List.of("篮球"), List.of(),
                List.of("电影", "篮球"), List.of(), List.of(), null, "运动");
        assertEquals(1, b.getTabooHits());
        assertFalse(b.isCompatible());
        assertEquals(52, b.getScore());
    }

    @Test void compositePhraseWithTabooHabitStillHits() {
        // 讨厌烟味、想找篮球搭子 vs 喜欢「边打篮球边抽烟」：人级雷点不因运动场景豁免，
        // 等价词族「抽烟」在复合短语中命中 -> 扣 15、沉底，不会把两人放一起。
        ScoreBreakdown b = score(List.of("跑步"), List.of("烟味"), List.of("打篮球搭子"),
                List.of("边打篮球边抽烟"), List.of(), List.of("打篮球搭子"), null, "运动");
        assertEquals(1, b.getTabooHits());
        assertFalse(b.isCompatible());
        assertTrue(b.getBlockedTags().contains("烟味"));
    }

    @Test void compositeFoodPhraseOnlyHitsInFoodDomain() {
        // 「麻辣火锅」含吃辣词族：约饭（美食）命中；约球（运动）按活动域豁免。
        ScoreBreakdown food = score(List.of("跑步"), List.of("吃辣"), List.of("打篮球搭子"),
                List.of("麻辣火锅"), List.of(), List.of("打篮球搭子"), null, "美食");
        assertEquals(1, food.getTabooHits());
        assertFalse(food.isCompatible());
        ScoreBreakdown sport = score(List.of("跑步"), List.of("吃辣"), List.of("打篮球搭子"),
                List.of("麻辣火锅"), List.of(), List.of("打篮球搭子"), null, "运动");
        assertEquals(0, sport.getTabooHits());
        assertTrue(sport.isCompatible());
    }

    @Test void tabooFamilyDoesNotOverGeneralizeOutsideFamily() {
        // 词族外的词仍严格精确归一：雷点「篮球」vs「篮球场散步」不得误判命中。
        ScoreBreakdown b = score(List.of("电影"), List.of("篮球"), List.of(),
                List.of("篮球场散步"), List.of(), List.of(), null);
        assertEquals(0, b.getTabooHits());
        assertTrue(b.isCompatible());
    }

    // ---------- 扩充词表：剧本杀 / 桌游等树内关联 ----------

    @Test void expandedTreeRecognizesTabletopAndBoardGames() {
        assertEquals(0.5, TagSemantics.similarity("剧本杀", "桌游"));
        assertEquals(0.5, TagSemantics.similarity("剧本杀", "狼人杀"));
        assertEquals(0.25, TagSemantics.similarity("剧本杀", "电影"));
        assertEquals(0, TagSemantics.similarity("剧本杀", "篮球"));
        assertEquals(1.0, TagSemantics.similarity("玩剧本杀", "剧本杀"));
        assertEquals("桌游", TagSemantics.canonical("桌游局"));
        assertEquals("密室逃脱", TagSemantics.canonical("密室"));
        ScoreBreakdown b = score(List.of("剧本杀"), List.of(), List.of(),
                List.of("桌游"), List.of(), List.of(), null);
        assertEquals(50, b.getScore());
        assertEquals(1, b.getSharedInterests());
    }

    @Test void expandedTreeCoversFourActivityRoots() {
        assertEquals(0.5, TagSemantics.similarity("自习", "考研"));
        assertEquals(0.5, TagSemantics.similarity("火锅", "烧烤"));
        assertEquals(0, TagSemantics.similarity("散步", "篮球"));
        assertEquals(0.25, TagSemantics.similarity("散步", "跑步"));
        assertEquals(0.25, TagSemantics.similarity("阅读", "电影"));
        assertEquals(0.5, TagSemantics.similarity("台球", "篮球"));
        assertEquals(0.5, TagSemantics.similarity("动漫", "电影"));
        assertEquals(0, TagSemantics.similarity("火锅", "篮球"));
        assertEquals(0, TagSemantics.similarity("剧本杀", "冷门词"));
    }

    @Test void expandedSynonymsNormalizeWritingVariants() {
        assertEquals("吃饭", TagSemantics.canonical("约饭"));
        assertEquals("追剧", TagSemantics.canonical("刷剧"));
        assertEquals("编程", TagSemantics.canonical("敲代码"));
        assertEquals("音乐", TagSemantics.canonical("听歌"));
        assertEquals("唱歌", TagSemantics.canonical("唱k"));
        assertEquals("ktv", TagSemantics.canonical("去KTV"));
        assertEquals("uno", TagSemantics.canonical("UNO"));
        assertEquals("摄影", TagSemantics.canonical("拍照"));
    }

    @Test void expandedTreeDomainsClassifyNewRoots() {
        assertEquals(TagSemantics.Domain.STUDY, TagSemantics.domain("考研"));
        assertEquals(TagSemantics.Domain.FOOD, TagSemantics.domain("火锅"));
        assertEquals(TagSemantics.Domain.ENTERTAINMENT, TagSemantics.domain("剧本杀"));
        assertEquals(TagSemantics.Domain.SPORT, TagSemantics.domain("台球"));
        assertEquals(TagSemantics.Domain.UNKNOWN, TagSemantics.domain("冷门词"));
    }

    @Test void expandedTreeIsStillConstantTime() {
        String[] tags = {"剧本杀", "桌游", "篮球", "跑步", "火锅", "自习", "电影", "冷门词"};
        long t0 = System.nanoTime();
        int checks = 0;
        for (int i = 0; i < 2000; i++) {
            for (String a : tags) for (String b : tags) {
                TagSemantics.similarity(a, b);
                checks++;
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 500, "概念树比对耗时异常: " + ms + "ms / " + checks + " 次");
    }
}
