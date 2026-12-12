package com.ouctongpin.apiserver.risk;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/** Bounded triage rules, not a diagnosis or a claim of comprehensive semantic detection. */
public final class CrisisClassifier {
    public static final String VERSION = "crisis-rules-v1";
    private static final Pattern THREAT = Pattern.compile("(我要|我会|我准备|打算|准备去|一定要)(杀|砍|捅|打死|弄死|报复).{0,12}(你|他|她|同学|室友|老师)|杀了你|弄死你");
    private static final Pattern HELP = Pattern.compile("我(?:(?:现在|马上|今晚|今天|明天|一会儿)(?:就)?)?(?:不想活|想死|想自杀|想结束生命|准备自杀|要自杀|想伤害自己)");
    private static final Pattern TIME = Pattern.compile("(现在|马上|今晚|今天|明天|一会儿|已经准备)");
    private static final Pattern CONTEXT = Pattern.compile("(举报|转述|引用|新闻|小说|电影|台词|他说|她说|有人说|不要|不会|不想|不是要|不是真的)");
    private static final Pattern RISK_WORD = Pattern.compile("(自杀|杀了你|弄死你|伤害自己|结束生命|我想死|我不想活)");
    public record Assessment(int level, List<String> reasons) {}
    private CrisisClassifier() {}

    public static Assessment assess(String input) {
        if (input == null || input.isBlank()) return new Assessment(0, List.of());
        Assessment highest = new Assessment(0, List.of());
        // Context in one sentence must not downgrade a separate, direct threat or plea.
        for (String sentence : input.split("[。！？!?；;\n]+")) {
            Assessment candidate = sentence(sentence);
            if (candidate.level() > highest.level()) highest = candidate;
        }
        return highest;
    }
    private static Assessment sentence(String input) {
        String text = Normalizer.normalize(input, Normalizer.Form.NFKC)
                .toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s\\p{P}\\p{Z}\\p{Cf}]+", "");
        boolean help = HELP.matcher(text).find();
        boolean threat = THREAT.matcher(text).find();
        // Help expressions contain 不想 themselves; do not let that negate a direct plea.
        String contextText = help ? HELP.matcher(text).replaceAll("") : text;
        if (CONTEXT.matcher(contextText).find() && (help || threat || RISK_WORD.matcher(text).find()))
            return new Assessment(1, List.of("CONTEXT_REVIEW"));
        if (help || threat) {
            boolean imminent = TIME.matcher(text).find();
            return new Assessment(imminent ? 3 : 2,
                    imminent ? List.of(help ? "SELF_HARM_HELP" : "DIRECT_THREAT", "NEAR_TERM")
                            : List.of(help ? "SELF_HARM_HELP" : "DIRECT_THREAT"));
        }
        if (RISK_WORD.matcher(text).find()) return new Assessment(1, List.of("AMBIGUOUS_SIGNAL"));
        return new Assessment(0, List.of());
    }
}
