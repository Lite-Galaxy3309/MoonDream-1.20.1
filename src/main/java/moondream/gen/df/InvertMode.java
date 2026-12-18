package moondream.gen.df;

/**
 * {@code minecraft:invert} 的候选语义。
 *
 * <p>这个节点 1.21.2 才有,而手上的反编译源码是 1.19.4 的,所以语义只能从用法反推。
 * the_moon 的 JSON 里它只出现一次:
 * {@code upper_bound = clamp(128 - 128*(0.2734375*invert(factor) - offset), -40, 320)},
 * 用来给 {@code find_top_surface} 一个起始高度。</p>
 *
 * <p>默认值由探针实测决定(拿三种候选算出的 {@code preliminary_surface_level} 去对真实地形顶面,
 * 谁对得多用谁),可以用 {@code -Dmoondream.invert=neg|one_minus|reciprocal} 覆盖。</p>
 */
public enum InvertMode {

    /** {@code -x} */
    NEG("neg"),
    /** {@code 1 - x} */
    ONE_MINUS("one_minus"),
    /** {@code 1 / x}(factor 的量级是 1~6) */
    RECIPROCAL("reciprocal");

    private final String key;

    InvertMode(String key) {
        this.key = key;
    }

    public String key() {
        return this.key;
    }

    public static InvertMode fromProperty(String raw) {
        if (raw != null) {
            for (InvertMode mode : values()) {
                if (mode.key.equalsIgnoreCase(raw.trim())) {
                    return mode;
                }
            }
        }
        // 默认值来自离线探针(_tools/moonprobe2):三种候选算出的 preliminary_surface_level
        // 和真实地形顶面比较,reciprocal 命中率最高(37/81,neg 只有 8/81)。
        // 注意 preliminary_surface_level 目前只在 surface_rule 里用,而 the_moon 的规则树
        // 在单一群系下全是 end_stone,所以这个值实际不影响地形 —— 选它是为了以后用得着时不至于错太远。
        return RECIPROCAL;
    }

    public static InvertMode fromSystemProperty() {
        return fromProperty(System.getProperty("moondream.invert"));
    }
}
