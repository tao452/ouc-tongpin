package com.ouctongpin.apiserver.match.service;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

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
 * 雷点扣分按 canonical 精确相等或等价词族命中（含复合短语子串，见 matchesTaboo），
 * 但不套概念树层级，避免「篮球」与「球类」关联时误扣分；
 * 并按标签类目区分「活动类雷点」与「人级雷点」，见 {@link Domain}。
 */
public final class TagSemantics {

    private TagSemantics() {}

    /** 标签类目：活动类雷点只在共同活动域内生效，人级/未知雷点全局生效。 */
    public enum Domain {
        SPORT, STUDY, FOOD, ENTERTAINMENT, LIFESTYLE, UNKNOWN;

        /** 是否属于「只在相关活动里才构成冲突」的活动类标签。 */
        public boolean isActivity() {
            return this == SPORT || this == STUDY || this == FOOD || this == ENTERTAINMENT;
        }
    }

    /** 跨活动域恒成立的人级雷点（生活习惯 / 履约行为），不随本次约伴场景豁免。 */
    private static final Set<String> LIFESTYLE_TAGS = Set.of(
            "烟味", "抽烟", "吸烟", "二手烟", "迟到", "放鸽子", "爽约", "失约",
            "临时取消", "临时失约", "不守时", "熬夜", "噪音", "邋遢", "脾气差",
            "不回消息", "已读不回", "借钱", "推销", "骚扰"
    );

    /**
     * 雷点等价词族：同一禁忌的多种写法。用于识别「边打篮球边抽烟」这类复合短语，
     * 只在词族内做子串包含（词长 >= 2），词族外的词仍只做精确归一相等，避免泛化误杀。
     */
    private static final Map<String, Set<String>> TABOO_FAMILY = Map.of(
            "烟味", Set.of("烟味", "抽烟", "吸烟", "二手烟"),
            "吃辣", Set.of("吃辣", "辣味", "麻辣", "辣椒"),
            "放鸽子", Set.of("放鸽子", "爽约", "失约", "临时取消", "临时失约"),
            "迟到", Set.of("迟到", "不守时"),
            "熬夜", Set.of("熬夜", "晚睡"),
            "噪音", Set.of("噪音", "吵闹", "喧哗")
    );

    /**
     * 雷点命中判定：canonical 后精确相等，或命中等价词族（含复合短语子串，词长 >= 2）。
     * 词族外的词（如「篮球」vs「球类」）仍严格精确相等，不套概念树层级。
     */
    public static boolean matchesTaboo(String taboo, String otherTrait) {
        String c = canonical(taboo);
        String t = canonical(otherTrait);
        if (c.isEmpty() || t.isEmpty()) return false;
        if (c.equals(t)) return true;
        Set<String> family = TABOO_FAMILY.get(c);
        if (family == null) return false;
        for (String alias : family) {
            if (alias.equals(t)) return true;
            if (alias.length() >= 2 && t.contains(alias)) return true;
        }
        return false;
    }

    private static Domain fromScene(String scene) {
        return switch (scene) {
            case "运动" -> Domain.SPORT;
            case "学习" -> Domain.STUDY;
            case "美食" -> Domain.FOOD;
            case "娱乐" -> Domain.ENTERTAINMENT;
            default -> Domain.UNKNOWN;
        };
    }

    /** 返回规范词的类目；未收录的词归 UNKNOWN（按人级保守处理，不做活动豁免）。 */
    public static Domain domain(String tag) {
        String c = canonical(tag);
        if (c.isEmpty()) return Domain.UNKNOWN;
        if (LIFESTYLE_TAGS.contains(c)) return Domain.LIFESTYLE;
        Domain byScene = fromScene(ScenePreference.sceneOf(c));
        if (byScene != Domain.UNKNOWN) return byScene;
        String root = rootOf(c);
        if ("运动".equals(root)) return Domain.SPORT;
        if ("学习".equals(root)) return Domain.STUDY;
        if ("美食".equals(root)) return Domain.FOOD;
        if ("娱乐".equals(root)) return Domain.ENTERTAINMENT;
        return Domain.UNKNOWN;
    }

    /** 返回本次所选场景对应的活动域；「其他 / 不限 / 空」归 UNKNOWN，不收窄雷点。 */
    public static Domain domainOfScene(String scene) {
        return scene == null ? Domain.UNKNOWN : fromScene(scene.trim());
    }

    /** 概念树顶层祖先；不在树中返回空串。 */
    private static String rootOf(String tag) {
        if (!PARENT.containsKey(tag)) return "";
        String cur = tag;
        for (int i = 0; i < 8; i++) {
            String parent = PARENT.get(cur);
            if (parent == null) return cur;
            cur = parent;
        }
        return cur;
    }

    /** 同义 / 错别字 / 动作前缀 → 规范词。可按需增补，不改动算法主体。 */
    private static final Map<String, String> SYNONYM = Map.ofEntries(
            // 球类与运动
            Map.entry("打篮球", "篮球"),
            Map.entry("篮球运动", "篮球"),
            Map.entry("蓝球", "篮球"),
            Map.entry("踢足球", "足球"),
            Map.entry("足球运动", "足球"),
            Map.entry("打羽毛球", "羽毛球"),
            Map.entry("羽毛球运动", "羽毛球"),
            Map.entry("打乒乓球", "乒乓球"),
            Map.entry("打排球", "排球"),
            Map.entry("打网球", "网球"),
            Map.entry("打台球", "台球"),
            Map.entry("桌球", "台球"),
            Map.entry("台球运动", "台球"),
            Map.entry("打保龄球", "保龄球"),
            Map.entry("打高尔夫", "高尔夫"),
            Map.entry("跑步运动", "跑步"),
            Map.entry("夜跑", "跑步"),
            Map.entry("晨跑", "跑步"),
            Map.entry("慢跑", "跑步"),
            Map.entry("跑步行", "跑步"),
            Map.entry("学游泳", "游泳"),
            Map.entry("游泳运动", "游泳"),
            Map.entry("游游泳", "游泳"),
            Map.entry("去游泳", "游泳"),
            Map.entry("健身运动", "健身"),
            Map.entry("去健身", "健身"),
            Map.entry("健身房", "健身"),
            Map.entry("撸铁", "健身"),
            Map.entry("力量训练", "健身"),
            Map.entry("骑行运动", "骑行"),
            Map.entry("骑自行车", "骑行"),
            Map.entry("骑单车", "骑行"),
            Map.entry("骑车", "骑行"),
            Map.entry("练瑜伽", "瑜伽"),
            Map.entry("做瑜伽", "瑜伽"),
            Map.entry("去散步", "散步"),
            Map.entry("遛弯儿", "遛弯"),
            Map.entry("校园走走", "校园漫步"),
            Map.entry("打飞盘", "飞盘"),
            Map.entry("跳街舞", "街舞"),
            Map.entry("学跳舞", "舞蹈"),
            Map.entry("爬山", "登山"),
            Map.entry("去爬山", "登山"),
            Map.entry("爬山运动", "登山"),
            // 学习与阅读
            Map.entry("看小说", "阅读"),
            Map.entry("读书", "阅读"),
            Map.entry("阅读书籍", "阅读"),
            Map.entry("上自习", "自习"),
            Map.entry("去自习", "自习"),
            Map.entry("去图书馆", "图书馆"),
            Map.entry("上图书馆", "图书馆"),
            Map.entry("复习", "备考"),
            Map.entry("期末复习", "备考"),
            Map.entry("写代码", "编程"),
            Map.entry("敲代码", "编程"),
            Map.entry("写程序", "编程"),
            Map.entry("记单词", "背单词"),
            Map.entry("考研究生", "考研"),
            Map.entry("六级", "四六级"),
            Map.entry("四级", "四六级"),
            // 美食
            Map.entry("去吃饭", "吃饭"),
            Map.entry("约饭", "吃饭"),
            Map.entry("干饭", "吃饭"),
            Map.entry("饭", "吃饭"),
            Map.entry("喝咖啡", "咖啡"),
            Map.entry("喝奶茶", "奶茶"),
            Map.entry("吃火锅", "火锅"),
            Map.entry("吃烧烤", "烧烤"),
            Map.entry("撸串", "烧烤"),
            Map.entry("吃甜品", "甜品"),
            Map.entry("吃甜点", "甜点"),
            Map.entry("下厨", "做饭"),
            Map.entry("煮饭", "做饭"),
            // 影视、音乐与娱乐
            Map.entry("看电影", "电影"),
            Map.entry("电影", "电影"),
            Map.entry("看剧", "追剧"),
            Map.entry("追剧", "追剧"),
            Map.entry("刷剧", "追剧"),
            Map.entry("看电视剧", "追剧"),
            Map.entry("看番", "动漫"),
            Map.entry("看动漫", "动漫"),
            Map.entry("看综艺", "综艺"),
            Map.entry("看纪录片", "纪录片"),
            Map.entry("打游戏", "游戏"),
            Map.entry("玩游戏", "游戏"),
            Map.entry("开黑", "游戏"),
            Map.entry("打电竞", "电竞"),
            Map.entry("听音乐", "音乐"),
            Map.entry("音乐欣赏", "音乐"),
            Map.entry("听歌", "音乐"),
            Map.entry("唱k", "唱歌"),
            Map.entry("唱卡拉ok", "唱歌"),
            Map.entry("k歌", "唱歌"),
            Map.entry("去ktv", "ktv"),
            Map.entry("玩桌游", "桌游"),
            Map.entry("桌游局", "桌游"),
            Map.entry("剧本杀局", "剧本杀"),
            Map.entry("玩剧本杀", "剧本杀"),
            Map.entry("打剧本杀", "剧本杀"),
            Map.entry("狼人杀局", "狼人杀"),
            Map.entry("玩狼人杀", "狼人杀"),
            Map.entry("密室", "密室逃脱"),
            Map.entry("玩密室", "密室逃脱"),
            Map.entry("密室逃脱局", "密室逃脱"),
            Map.entry("打麻将", "麻将"),
            Map.entry("搓麻将", "麻将"),
            Map.entry("下围棋", "围棋"),
            Map.entry("下象棋", "象棋"),
            Map.entry("拍照", "摄影"),
            Map.entry("去旅行", "旅行"),
            Map.entry("旅游", "旅行"),
            Map.entry("看展", "逛展"),
            Map.entry("画画", "绘画"),
            Map.entry("画素描", "素描")
    );

    /**
     * 轻量级概念树：具体词 → 直接上位词。相似度只在这棵树内计算。
     * 固定 4 个顶层根（运动 / 学习 / 美食 / 娱乐），树深不超过 3 层：
     * 同父词 0.5、同根跨类词 0.25、跨根或树外词 0，既有口径保持不变。
     */
    private static final Map<String, String> PARENT = Map.ofEntries(
            // 运动 → 球类
            Map.entry("篮球", "球类"),
            Map.entry("足球", "球类"),
            Map.entry("羽毛球", "球类"),
            Map.entry("乒乓球", "球类"),
            Map.entry("排球", "球类"),
            Map.entry("网球", "球类"),
            Map.entry("台球", "球类"),
            Map.entry("保龄球", "球类"),
            Map.entry("棒球", "球类"),
            Map.entry("垒球", "球类"),
            Map.entry("手球", "球类"),
            Map.entry("门球", "球类"),
            Map.entry("高尔夫", "球类"),
            Map.entry("壁球", "球类"),
            Map.entry("球类", "运动"),
            // 运动直挂
            Map.entry("跑步", "运动"),
            Map.entry("游泳", "运动"),
            Map.entry("健身", "运动"),
            Map.entry("登山", "运动"),
            Map.entry("骑行", "运动"),
            Map.entry("瑜伽", "运动"),
            Map.entry("打球", "运动"),
            // 步行类独立成中间节点：与球类隔两层 → 0（不把「喜欢篮球」误当「喜欢散步」），
            // 与跑步（直挂运动根）隔一层 → 0.25，树深仍 <=3 层。
            Map.entry("散步", "步行"),
            Map.entry("步行", "运动"),
            Map.entry("遛弯", "步行"),
            Map.entry("校园漫步", "步行"),
            Map.entry("走走", "步行"),
            Map.entry("徒步", "步行"),
            Map.entry("看海", "运动"),
            Map.entry("海边", "运动"),
            Map.entry("露营", "运动"),
            Map.entry("钓鱼", "运动"),
            Map.entry("滑板", "运动"),
            Map.entry("轮滑", "运动"),
            Map.entry("滑冰", "运动"),
            Map.entry("滑雪", "运动"),
            Map.entry("攀岩", "运动"),
            Map.entry("拳击", "运动"),
            Map.entry("武术", "运动"),
            Map.entry("太极", "运动"),
            Map.entry("跳绳", "运动"),
            Map.entry("飞盘", "运动"),
            Map.entry("舞蹈", "运动"),
            Map.entry("街舞", "运动"),
            Map.entry("拉丁舞", "运动"),
            Map.entry("普拉提", "运动"),
            Map.entry("拉伸", "运动"),
            Map.entry("射箭", "运动"),
            // 学习
            Map.entry("自习", "学习"),
            Map.entry("图书馆", "学习"),
            Map.entry("考研", "学习"),
            Map.entry("备考", "学习"),
            Map.entry("英语", "学习"),
            Map.entry("编程", "学习"),
            Map.entry("刷题", "学习"),
            Map.entry("论文", "学习"),
            Map.entry("高数", "学习"),
            Map.entry("数学", "学习"),
            Map.entry("专业课", "学习"),
            Map.entry("实验", "学习"),
            Map.entry("竞赛", "学习"),
            Map.entry("科创", "学习"),
            Map.entry("讲座", "学习"),
            Map.entry("背单词", "学习"),
            Map.entry("考公", "学习"),
            Map.entry("考编", "学习"),
            Map.entry("雅思", "学习"),
            Map.entry("托福", "学习"),
            Map.entry("四六级", "学习"),
            Map.entry("书法", "学习"),
            Map.entry("练字", "学习"),
            // 美食
            Map.entry("吃饭", "美食"),
            Map.entry("食堂", "美食"),
            Map.entry("探店", "美食"),
            Map.entry("咖啡", "美食"),
            Map.entry("聚餐", "美食"),
            Map.entry("吃辣", "美食"),
            Map.entry("火锅", "美食"),
            Map.entry("烧烤", "美食"),
            Map.entry("奶茶", "美食"),
            Map.entry("甜品", "美食"),
            Map.entry("麻辣烫", "美食"),
            Map.entry("日料", "美食"),
            Map.entry("韩餐", "美食"),
            Map.entry("西餐", "美食"),
            Map.entry("自助", "美食"),
            Map.entry("早茶", "美食"),
            Map.entry("夜宵", "美食"),
            Map.entry("烘焙", "美食"),
            Map.entry("做饭", "美食"),
            Map.entry("面食", "美食"),
            Map.entry("拉面", "美食"),
            Map.entry("螺蛳粉", "美食"),
            Map.entry("小龙虾", "美食"),
            Map.entry("烤肉", "美食"),
            Map.entry("串串", "美食"),
            Map.entry("水果", "美食"),
            Map.entry("甜点", "美食"),
            // 娱乐 → 影视
            Map.entry("电影", "影视"),
            Map.entry("追剧", "影视"),
            Map.entry("动漫", "影视"),
            Map.entry("动画", "影视"),
            Map.entry("综艺", "影视"),
            Map.entry("纪录片", "影视"),
            Map.entry("短剧", "影视"),
            Map.entry("电视剧", "影视"),
            Map.entry("影视", "娱乐"),
            // 娱乐直挂
            Map.entry("音乐", "娱乐"),
            Map.entry("游戏", "娱乐"),
            Map.entry("阅读", "娱乐"),
            Map.entry("摄影", "娱乐"),
            Map.entry("旅行", "娱乐"),
            Map.entry("绘画", "娱乐"),
            Map.entry("桌游", "娱乐"),
            Map.entry("剧本杀", "娱乐"),
            Map.entry("狼人杀", "娱乐"),
            Map.entry("密室逃脱", "娱乐"),
            Map.entry("血染钟楼", "娱乐"),
            Map.entry("阿瓦隆", "娱乐"),
            Map.entry("三国杀", "娱乐"),
            Map.entry("uno", "娱乐"),
            Map.entry("麻将", "娱乐"),
            Map.entry("围棋", "娱乐"),
            Map.entry("象棋", "娱乐"),
            Map.entry("棋牌", "娱乐"),
            Map.entry("下棋", "娱乐"),
            Map.entry("唱歌", "娱乐"),
            Map.entry("ktv", "娱乐"),
            Map.entry("演唱会", "娱乐"),
            Map.entry("音乐节", "娱乐"),
            Map.entry("乐队", "娱乐"),
            Map.entry("乐器", "娱乐"),
            Map.entry("吉他", "娱乐"),
            Map.entry("钢琴", "娱乐"),
            Map.entry("听歌", "娱乐"),
            Map.entry("手游", "娱乐"),
            Map.entry("端游", "娱乐"),
            Map.entry("主机游戏", "娱乐"),
            Map.entry("电竞", "娱乐"),
            Map.entry("话剧", "娱乐"),
            Map.entry("脱口秀", "娱乐"),
            Map.entry("舞台剧", "娱乐"),
            Map.entry("漫展", "娱乐"),
            Map.entry("二次元", "娱乐"),
            Map.entry("拍照", "娱乐"),
            Map.entry("约拍", "娱乐"),
            Map.entry("写真", "娱乐"),
            Map.entry("旅游", "娱乐"),
            Map.entry("逛展", "娱乐"),
            Map.entry("博物馆", "娱乐"),
            Map.entry("citywalk", "娱乐"),
            Map.entry("画画", "娱乐"),
            Map.entry("素描", "娱乐"),
            Map.entry("手作", "娱乐"),
            Map.entry("陶艺", "娱乐"),
            Map.entry("插花", "娱乐"),
            Map.entry("酒吧", "娱乐"),
            Map.entry("蹦迪", "娱乐")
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
