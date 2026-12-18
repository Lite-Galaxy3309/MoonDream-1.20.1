package moondream.gen.df;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import moondream.gen.noise.NormalNoise;
import moondream.gen.noise.NoiseFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * 把 the_moon 的 {@code noise_settings} JSON 变成可求值的 {@link DensityFunction} 树。
 *
 * <p>支持 the_moon 用到的全部节点:constant / noise / shifted_noise / add / mul / min / max /
 * abs / square / clamp / y_clamped_gradient / interpolated / flat_cache / cache_2d / cache_once /
 * blend_density / range_choice / weird_scaled_sampler / squeeze / quarter_negative /
 * half_negative / cube,以及 1.21.2 才有的 invert、find_top_surface。
 * 遇到没实现的类型会抛异常并写清类型名 —— 宁可退回简易地形,也不要悄悄算错。</p>
 */
public final class DensityParser {

    private final VanillaGraph vanilla;
    private final InvertMode invertMode;
    private final Map<String, NormalNoise> noises = new HashMap<String, NormalNoise>();
    private final boolean legacyRandomSource;
    private final long seed;

    public DensityParser(long seed, boolean legacyRandomSource, InvertMode invertMode) {
        this.seed = seed;
        this.legacyRandomSource = legacyRandomSource;
        this.invertMode = invertMode;
        this.vanilla = new VanillaGraph(seed, legacyRandomSource);
    }

    public VanillaGraph vanilla() {
        return this.vanilla;
    }

    public NormalNoise noise(String id) {
        NormalNoise noise = this.noises.get(id);
        if (noise == null) {
            noise = NoiseFactory.normalNoise(this.seed, id, this.legacyRandomSource);
            this.noises.put(id, noise);
        }
        return noise;
    }

    public DensityFunction parse(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("密度函数是 null");
        }
        if (element.isJsonPrimitive()) {
            JsonPrimitive primitive = element.getAsJsonPrimitive();
            if (primitive.isNumber()) {
                return Nodes.constant(primitive.getAsDouble());
            }
            if (primitive.isString()) {
                return this.vanilla.get(primitive.getAsString());
            }
            throw new IllegalArgumentException("看不懂的密度函数: " + primitive);
        }

        JsonObject object = element.getAsJsonObject();
        if (!object.has("type")) {
            throw new IllegalArgumentException("密度函数缺少 type: " + object);
        }
        String type = object.get("type").getAsString();
        String simple = type.indexOf(':') >= 0 ? type.substring(type.indexOf(':') + 1) : type;

        if ("constant".equals(simple)) {
            return Nodes.constant(object.get("argument").getAsDouble());
        }
        if ("noise".equals(simple)) {
            return Nodes.noise(noise(requireString(object, "noise")),
                    number(object, "xz_scale", 1.0D), number(object, "y_scale", 1.0D));
        }
        if ("shifted_noise".equals(simple)) {
            return Nodes.shiftedNoise(
                    parse(object.get("shift_x")),
                    object.has("shift_y") ? parse(object.get("shift_y")) : Nodes.zero(),
                    parse(object.get("shift_z")),
                    number(object, "xz_scale", 1.0D),
                    number(object, "y_scale", 1.0D),
                    noise(requireString(object, "noise")));
        }
        if ("add".equals(simple)) {
            return Nodes.add(parse(object.get("argument1")), parse(object.get("argument2")));
        }
        if ("mul".equals(simple)) {
            return Nodes.mul(parse(object.get("argument1")), parse(object.get("argument2")));
        }
        if ("min".equals(simple)) {
            return Nodes.min(parse(object.get("argument1")), parse(object.get("argument2")));
        }
        if ("max".equals(simple)) {
            return Nodes.max(parse(object.get("argument1")), parse(object.get("argument2")));
        }
        if ("abs".equals(simple)) {
            return Nodes.mapped(Nodes.Mapped.ABS, parse(object.get("argument")));
        }
        if ("square".equals(simple)) {
            return Nodes.mapped(Nodes.Mapped.SQUARE, parse(object.get("argument")));
        }
        if ("cube".equals(simple)) {
            return Nodes.mapped(Nodes.Mapped.CUBE, parse(object.get("argument")));
        }
        if ("half_negative".equals(simple)) {
            return Nodes.mapped(Nodes.Mapped.HALF_NEGATIVE, parse(object.get("argument")));
        }
        if ("quarter_negative".equals(simple)) {
            return Nodes.mapped(Nodes.Mapped.QUARTER_NEGATIVE, parse(object.get("argument")));
        }
        if ("squeeze".equals(simple)) {
            return Nodes.mapped(Nodes.Mapped.SQUEEZE, parse(object.get("argument")));
        }
        if ("clamp".equals(simple)) {
            return Nodes.clamp(parse(object.get("input")),
                    object.get("min").getAsDouble(), object.get("max").getAsDouble());
        }
        if ("y_clamped_gradient".equals(simple)) {
            return Nodes.yClampedGradient(
                    object.get("from_y").getAsInt(), object.get("to_y").getAsInt(),
                    object.get("from_value").getAsDouble(), object.get("to_value").getAsDouble());
        }
        if ("interpolated".equals(simple)) {
            return Nodes.interpolated(parse(object.get("argument")));
        }
        if ("flat_cache".equals(simple)) {
            return Nodes.flatCache(parse(object.get("argument")));
        }
        if ("cache_2d".equals(simple)) {
            return Nodes.cache2d(parse(object.get("argument")));
        }
        if ("cache_once".equals(simple) || "cache_all_in_cell".equals(simple)) {
            return Nodes.cacheOnce(parse(object.get("argument")));
        }
        if ("blend_density".equals(simple)) {
            return Nodes.blendDensity(parse(object.get("argument")));
        }
        if ("range_choice".equals(simple)) {
            return Nodes.rangeChoice(parse(object.get("input")),
                    object.get("min_inclusive").getAsDouble(),
                    object.get("max_exclusive").getAsDouble(),
                    parse(object.get("when_in_range")),
                    parse(object.get("when_out_of_range")));
        }
        if ("weird_scaled_sampler".equals(simple)) {
            String mapper = object.has("rarity_value_mapper")
                    ? object.get("rarity_value_mapper").getAsString() : "type_1";
            return Nodes.weirdScaledSampler(parse(object.get("input")),
                    noise(requireString(object, "noise")), "type_2".equals(mapper));
        }
        if ("invert".equals(simple)) {
            return Nodes.invert(parse(object.get("argument")), this.invertMode);
        }
        if ("find_top_surface".equals(simple)) {
            int cellHeight = object.has("cell_height") ? object.get("cell_height").getAsInt() : 8;
            int lowerBound = object.has("lower_bound") ? object.get("lower_bound").getAsInt() : -64;
            return Nodes.findTopSurface(cellHeight, parse(object.get("density")), lowerBound,
                    parse(object.get("upper_bound")));
        }

        throw new IllegalArgumentException("还没实现的密度函数类型: " + type
                + "(the_moon 之外的 JSON 里可能还有 spline / end_islands 等,需要另外补)");
    }

    /* ------------------------------------------------------------------ 工具 */

    private static String requireString(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            throw new IllegalArgumentException("字段 " + key + " 缺失或不是字符串: " + object);
        }
        return element.getAsString();
    }

    private static double number(JsonObject object, String key, double fallback) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            return fallback;
        }
        return element.getAsDouble();
    }

    /** spline 里 points 的 value 可能是数字,也可能是嵌套 spline —— 目前 JSON 里没用到,先不实现。 */
    public static void unsupported(JsonArray array) {
        throw new IllegalArgumentException("暂不支持 spline 节点: " + array);
    }
}
