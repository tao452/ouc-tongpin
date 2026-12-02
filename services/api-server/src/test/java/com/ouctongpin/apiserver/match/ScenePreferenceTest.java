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

    @Test void scoreRemainsBoundedAndAbsentPreferencesDoNotInventMatches() {
        assertEquals(100, ScenePreference.apply(100, "运动", List.of("篮球")).score());
        assertEquals(0, ScenePreference.apply(0, "运动", List.of()).score());
        assertEquals(70, ScenePreference.apply(100, "学习", List.of("篮球")).score());
    }
}
