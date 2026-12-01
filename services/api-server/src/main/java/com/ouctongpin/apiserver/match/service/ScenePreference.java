package com.ouctongpin.apiserver.match.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 本次活动偏好独立于长期画像；只读取画像标签，不读取心情或临时状态。 */
public final class ScenePreference {
    private ScenePreference() {}

    private static final Map<String, Set<String>> ACTIVITIES = Map.of(
            "运动", Set.of("运动", "篮球", "足球", "排球", "羽毛球", "乒乓球", "网球", "跑步", "游泳", "健身", "骑行", "打球"),
            "学习", Set.of("学习", "自习", "阅读", "读书", "图书馆", "考研", "备考", "英语", "编程"),
            "美食", Set.of("美食", "吃饭", "饭", "干饭", "食堂", "探店", "咖啡", "聚餐"),
            "娱乐", Set.of("娱乐", "电影", "看电影", "游戏", "桌游", "音乐", "唱歌", "摄影", "剧本杀"),
            "散步", Set.of("散步", "看海", "海边", "遛弯", "校园漫步", "走走"));

    public record Result(int score, String scene, List<String> matchedTags) {}

    @SafeVarargs
    public static Result apply(int profileScore, String requestedScene, List<String>... groups) {
        String scene = requestedScene == null ? "" : requestedScene.trim();
        if (scene.isEmpty() || "不限".equals(scene)) return new Result(profileScore, "", List.of());
        Set<String> activities = ACTIVITIES.getOrDefault(scene, Set.of(scene));
        List<String> hits = new ArrayList<>();
        for (List<String> group : groups) {
            if (group == null) continue;
            for (String tag : group) {
                if (tag == null) continue;
                String value = tag.trim().replaceFirst("搭子$", "");
                if (activities.contains(value) && !hits.contains(tag)) hits.add(tag);
            }
        }
        // 画像占 70%，当前活动占 30%；重复点击、标签数量不产生额外分数。
        int score = (int) Math.round(profileScore * 0.7) + (hits.isEmpty() ? 0 : 30);
        return new Result(Math.max(0, Math.min(100, score)), scene, List.copyOf(hits));
    }
}
