package com.ouctongpin.apiserver.match.service;

import java.util.HashMap;
import java.util.Map;

/**
 * 标签语义归一与相似度（US-12）。
 *
 * 标签是用户自由输入的短文本（<=12 字），同一个意思会有多种写法。本类提供两层能力：
 *   1. canonical：同义 / 错别字 / 动作前缀归一到规范词，如「打篮球」「蓝球」→「篮球」；
 *   2. similarity：基于一张极小的概念树给「相关但不同词」部分相似度，
 *      如「篮球」vs「球类」同祖先得 0.5，「篮球」vs「跑步」隔一层得 0.25。
 *
 * 刻意不引入分词 / 词向量 / 外部服务：纯函数、零依赖、可单测、结果可解释，
 * 便于写进 US-12 的业务口径 A/B 示例。
 *
 * 雷点扣分只比较 canonical 归一后的精确值，避免「篮球」与「球类」关联时误扣分。
 */
public final class TagSemantics {

    private TagSemantics() {}

    /** 同义 / 错别字 / 动作前缀 → 规范词。可按需增补，不改动算法主体。 */
    private static final Map<String, String> SYNONYM = Map.ofEntries(
            Map.entry("打篮球", "篮球"),
            Map.entry("篮球运动", "篮球"),
            Map.entry("蓝球", "篮球"),
            Map.entry("踢足球", "足球"),
            Map.entry("足球运动", "足球"),
            Map.entry("打羽毛球", "羽毛球"),
            Map.entry("羽毛球运动", "羽毛球"),
            Map.entry("看电影", "电影"),
            Map.entry("电影", "电影"),
            Map.entry("看剧", "追剧"),
            Map.entry("追剧", "追剧"),
            Map.entry("跑步运动", "跑步"),
            Map.entry("夜跑", "跑步"),
            Map.entry("晨跑", "跑步"),
            Map.entry("健身运动", "健身"),
            Map.entry("去健身", "健身"),
            Map.entry("打游戏", "游戏"),
            Map.entry("玩游戏", "游戏"),
            Map.entry("听音乐", "音乐"),
            Map.entry("音乐欣赏", "音乐"),
            Map.entry("学游泳", "游泳"),
            Map.entry("游泳运动", "游泳"),
            Map.entry("爬山", "登山"),
            Map.entry("去爬山", "登山"),
            Map.entry("爬山运动", "登山"),
            Map.entry("骑行运动", "骑行"),
            Map.entry("看小说", "阅读"),
            Map.entry("读书", "阅读"),
            Map.entry("阅读书籍", "阅读")
    );

    /** 极小的概念树：具体词 → 直接上位词。相似度只在这棵树内计算。 */
    private static final Map<String, String> PARENT = Map.ofEntries(
            Map.entry("篮球", "球类"),
            Map.entry("足球", "球类"),
            Map.entry("羽毛球", "球类"),
            Map.entry("乒乓球", "球类"),
            Map.entry("排球", "球类"),
            Map.entry("网球", "球类"),
            Map.entry("球类", "运动"),
            Map.entry("跑步", "运动"),
            Map.entry("游泳", "运动"),
            Map.entry("健身", "运动"),
            Map.entry("登山", "运动"),
            Map.entry("骑行", "运动"),
            Map.entry("瑜伽", "运动"),
            Map.entry("电影", "影视"),
            Map.entry("追剧", "影视"),
            Map.entry("影视", "娱乐"),
            Map.entry("音乐", "娱乐"),
            Map.entry("游戏", "娱乐"),
            Map.entry("阅读", "娱乐"),
            Map.entry("摄影", "娱乐"),
            Map.entry("旅行", "娱乐"),
            Map.entry("绘画", "娱乐")
    );

    private static final double SAME = 1.0;
    private static final double NEAR = 0.5;
    private static final double FAR = 0.25;

    /** 归一到规范词：去空白、去动作前缀、查同义表；未在词典中的词原样返回（小写trim）。 */
    public static String canonical(String tag) {
        if (tag == null) return "";
        String t = tag.trim().toLowerCase().replaceAll("\\s+", "");
        if (t.isEmpty()) return "";
        String hit = SYNONYM.get(t);
        if (hit != null) return hit;
        return t;
    }

    /** 场景和「想找」共用的活动名。仅处理活动意愿，不改变雷点与真实兴趣的比较。 */
    static String canonicalActivity(String tag) {
        return tag == null ? "" : canonical(tag.trim().replaceFirst("搭子$", ""));
    }

    /**
     * 概念树内两个规范词的相似度：
     *   同一个词 1.0；同直接上位（篮球/足球）或父子（篮球/球类）0.5；
     *   隔一层（篮球/运动、篮球/跑步）0.25；不在同一棵树或树外未知词 0。
     * 调用方应传 canonical 后的词，这里再归一一次保证安全。
     */
    public static double similarity(String a, String b) {
        String ca = canonical(a);
        String cb = canonical(b);
        if (ca.isEmpty() || cb.isEmpty()) return 0;
        if (ca.equals(cb)) return SAME;
        if (!PARENT.containsKey(ca) || !PARENT.containsKey(cb)) return 0;

        int distance = treeDistance(ca, cb);
        if (distance <= 2) return NEAR;
        if (distance == 3) return FAR;
        return 0;
    }

    /** 两个词在概念树上的边数（经最近公共祖先）；不可达返回 Integer.MAX_VALUE。 */
    private static int treeDistance(String a, String b) {
        Map<String, Integer> pathA = pathToRoot(a);
        Map<String, Integer> pathB = pathToRoot(b);
        int best = Integer.MAX_VALUE;
        for (Map.Entry<String, Integer> e : pathB.entrySet()) {
            Integer da = pathA.get(e.getKey());
            if (da != null) best = Math.min(best, da + e.getValue());
        }
        return best;
    }

    /** 从该词到根的路径：词→距离（自己 0，父 1，祖 2…）。 */
    private static Map<String, Integer> pathToRoot(String tag) {
        Map<String, Integer> path = new HashMap<>();
        String cur = tag;
        int d = 0;
        while (cur != null && d < 8 && path.putIfAbsent(cur, d) == null) {
            cur = PARENT.get(cur);
            d++;
        }
        return path;
    }
}
