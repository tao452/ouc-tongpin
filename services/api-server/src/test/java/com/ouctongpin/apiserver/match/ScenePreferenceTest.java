package com.ouctongpin.apiserver.match;

import com.ouctongpin.apiserver.match.service.ScenePreference;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ScenePreferenceTest {
    @Test void noSelectionPreservesProfileScore() {
        assertEquals(90, ScenePreference.apply(90, null, List.of("篮球")).score());
        assertEquals(90, ScenePreference.apply(90, "不限", List.of("篮球")).score());
    }

    @Test void aliasesAndPartnerTagsCountOnlyOnce() {
        var one = ScenePreference.apply(80, "学习", List.of("自习搭子"));
        var many = ScenePreference.apply(80, "学习", List.of("自习搭子", "阅读", "阅读"));
        assertEquals(one.score(), many.score());
        assertEquals(List.of("自习搭子", "阅读"), many.matchedTags());
        assertTrue(ScenePreference.apply(80, "娱乐", List.of("不喜欢电影")).matchedTags().isEmpty());
    }

    @Test void halfPointsRoundUpExactlyAfterTabooPenalty() {
        // 100 - 15 = 85。画像占七成，59.5 应舍入到 60。
        assertEquals(90, ScenePreference.apply(85, "运动", List.of("篮球")).score());
        assertEquals(60, ScenePreference.apply(85, "学习", List.of("篮球")).score());
    }

    @Test void scoreRemainsBoundedAndAbsentPreferencesDoNotInventMatches() {
        assertEquals(100, ScenePreference.apply(100, "运动", List.of("篮球")).score());
        assertEquals(0, ScenePreference.apply(0, "运动", List.of()).score());
        assertEquals(70, ScenePreference.apply(100, "学习", List.of("篮球")).score());
    }

    // ---------- 场景命中与画像走同一套语义归一（写法差异不漏命中） ----------

    @Test void sceneHitUsesSameCanonicalAsProfileScorer() {
        // 同义归一：打篮球/蓝球 → 篮球，看电影 → 电影，应与规范词一样命中场景。
        assertEquals(85, ScenePreference.apply(78, "运动", List.of("打篮球")).score());
        assertEquals(85, ScenePreference.apply(78, "运动", List.of("蓝球")).score());
        assertEquals(85, ScenePreference.apply(78, "娱乐", List.of("看电影")).score());
        assertEquals(1, ScenePreference.apply(78, "运动", List.of("打篮球")).matchedTags().size());
        // 活动词表侧也归一：娱乐词表含「看电影」，归一后与「电影」同一集合，不重复计分。
        var both = ScenePreference.apply(78, "娱乐", List.of("电影", "看电影"));
        assertEquals(85, both.score());
        assertEquals(2, both.matchedTags().size());
    }

    @Test void sceneHitKeepsTabooAndHierarchyBoundaries() {
        // 「搭子」后缀仍被去掉后归一。
        assertEquals(85, ScenePreference.apply(78, "运动", List.of("篮球搭子")).score());
        // 概念层级不用于场景命中：球类/运动 不与篮球等同，避免扩大加分范围。
        assertTrue(ScenePreference.apply(78, "运动", List.of("球类")).matchedTags().isEmpty());
        // 否定词语义不误命中：不喜欢电影 ≠ 喜欢电影。
        assertTrue(ScenePreference.apply(78, "娱乐", List.of("不喜欢电影")).matchedTags().isEmpty());
        // 空串 / 空白归一后不算命中。
        assertTrue(ScenePreference.apply(78, "运动", List.of("  ")).matchedTags().isEmpty());
    }

    @Test void walkingWordsMergedIntoSportsNoLongerAScene() {
        // 散步是轻度运动：看海/遛弯等词现在归入「运动」，不再单列分类。
        assertEquals(85, ScenePreference.apply(78, "运动", List.of("散步")).score());
        assertEquals(85, ScenePreference.apply(78, "运动", List.of("看海")).score());
        assertEquals(85, ScenePreference.apply(78, "运动", List.of("遛弯")).score());
        // 「散步」不再是可选场景：传旧分类名时退化为按字面匹配，画像标签里没有该词则不命中。
        assertTrue(ScenePreference.apply(78, "散步", List.of("篮球")).matchedTags().isEmpty());
    }
}
