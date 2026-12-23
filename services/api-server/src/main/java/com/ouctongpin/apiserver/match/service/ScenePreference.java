package com.ouctongpin.apiserver.match.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 本次活动偏好独立于长期画像；只读取画像标签，不读取心情或临时状态。 */
public final class ScenePreference {
    private ScenePreference() {}

    private static final Map<String, Set<String>> ACTIVITIES = Map.of(
            // 散步是轻度运动，不再单列一类；看海/遛弯等词并入运动，避免与运动重叠。
            "运动", Set.of("运动", "篮球", "足球", "排球", "羽毛球", "乒乓球", "网球", "跑步", "游泳", "健身", "骑行", "打球",
                    "散步", "看海", "海边", "遛弯", "校园漫步", "走走"),
            "学习", Set.of("学习", "自习", "阅读", "读书", "图书馆", "考研", "备考", "英语", "编程"),
            "美食", Set.of("美食", "吃饭", "饭", "干饭", "食堂", "探店", "咖啡", "聚餐", "吃辣", "火锅", "烧烤", "奶茶", "甜品"),
            "娱乐", Set.of("娱乐", "电影", "看电影", "游戏", "桌游", "音乐", "唱歌", "摄影", "剧本杀"));

    /** 活动词表也归一到 canonical 空间，与用户标签在同一口径比对，写法差异不再漏命中。 */
    private static final Map<String, Set<String>> CANONICAL_ACTIVITIES = buildCanonicalActivities();
    /** canonical 词 → 所属场景，供雷点按活动域判定是否相关。 */
    private static final Map<String, String> CANONICAL_TO_SCENE = buildCanonicalToScene();

    private static Map<String, Set<String>> buildCanonicalActivities() {
        Map<String, Set<String>> result = new HashMap<>();
        for (Map.Entry<String, Set<String>> entry : ACTIVITIES.entrySet()) {
            Set<String> canonical = new HashSet<>();
            for (String tag : entry.getValue()) {
                String c = TagSemantics.canonical(tag);
                if (!c.isEmpty()) canonical.add(c);
            }
            result.put(entry.getKey(), Set.copyOf(canonical));
        }
        return Map.copyOf(result);
    }

    private static Map<String, String> buildCanonicalToScene() {
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, Set<String>> entry : CANONICAL_ACTIVITIES.entrySet()) {
            for (String tag : entry.getValue()) result.put(tag, entry.getKey());
        }
        return Map.copyOf(result);
    }

    /** 返回规范词所属场景名（运动/学习/美食/娱乐），未知词返回空串。 */
    static String sceneOf(String canonicalTag) {
        return CANONICAL_TO_SCENE.getOrDefault(canonicalTag, "");
    }

    public record Result(int score, String scene, List<String> matchedTags) {}

    @SafeVarargs
    public static Result apply(int profileScore, String requestedScene, List<String>... groups) {
        String scene = requestedScene == null ? "" : requestedScene.trim();
        if (scene.isEmpty() || "不限".equals(scene)) return new Result(profileScore, "", List.of());
        Set<String> activities = CANONICAL_ACTIVITIES.getOrDefault(scene,
                Set.of(TagSemantics.canonicalActivity(scene)));
        List<String> hits = new ArrayList<>();
        for (List<String> group : groups) {
            if (group == null) continue;
            for (String tag : group) {
                if (tag == null) continue;
                String value = TagSemantics.canonicalActivity(tag);
                if (!value.isEmpty() && activities.contains(value) && !hits.contains(tag)) hits.add(tag);
            }
        }
        // 画像占 70%，当前活动占 30%；重复点击、标签数量不产生额外分数。
        // 画像分为 0..100 的整数，按十分位四舍五入，避免 85 × 0.7 被算成 59.499…。
        int score = (profileScore * 7 + 5) / 10 + (hits.isEmpty() ? 0 : 30);
        return new Result(Math.max(0, Math.min(100, score)), scene, List.copyOf(hits));
    }
}
