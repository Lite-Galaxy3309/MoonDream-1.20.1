package moondream.village;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 原版模板池({@code data/minecraft/worldgen/template_pool/village/**})。
 *
 * <p>对应原版 {@code StructureTemplatePool} + {@code StructurePoolElement} 的<b>读</b>这一侧:
 * 每个池子里是一串带权重的"元件",元件的 {@code element_type} 有四种:</p>
 * <ul>
 *   <li>{@code single_pool_element} / {@code legacy_single_pool_element} —— 一个结构件</li>
 *   <li>{@code list_pool_element} —— 几个元件叠在一起放(村庄没用,支持一下)</li>
 *   <li>{@code feature_pool_element} —— 一个原版 feature(橡树、花、干草堆)</li>
 *   <li>{@code empty_pool_element} —— 空(终止符,拼装时遇到就停)</li>
 * </ul>
 *
 * <p>原版把权重"展开"成重复项再随机取,所以这里也一样展开,取法才和原版一致。</p>
 */
public final class VillagePools {

    /** 从插件 jar / 磁盘读资源(探针可以换成普通文件读取)。 */
    public interface Resources {
        InputStream open(String path) throws IOException;
    }

    public static final class Element {
        /** 结构件路径,{@code village/plains/houses/plains_small_house_1};空/feature 元件为 null。 */
        public final String template;
        /** feature id,{@code minecraft:oak} 之类;不是 feature 元件为 null。 */
        public final String feature;
        /** 处理器名(应用在这个元件上的方块替换),{@code minecraft:mossify_20_percent} 之类。 */
        public final String processors;
        /** 投影方式:{@code true} = rigid(整体平移),{@code false} = terrain_matching(逐列贴地)。 */
        public final boolean rigid;
        /** {@code list_pool_element} 的子元件。 */
        public final List<Element> children;
        /** {@code empty_pool_element}。 */
        public final boolean empty;

        Element(String template, String feature, String processors, boolean rigid,
                List<Element> children, boolean empty) {
            this.template = template;
            this.feature = feature;
            this.processors = processors;
            this.rigid = rigid;
            this.children = children;
            this.empty = empty;
        }

        public static Element empty() {
            return new Element(null, null, null, true, Collections.<Element>emptyList(), true);
        }

        @Override
        public String toString() {
            if (this.empty) {
                return "Empty";
            }
            if (this.feature != null) {
                return "Feature[" + this.feature + "]";
            }
            return (this.rigid ? "Rigid[" : "Terrain[") + this.template + "]";
        }
    }

    public static final class Pool {
        public final String id;
        /** 已按权重展开的元件列表(可能重复)。 */
        public final List<Element> templates;
        /** 回退池名,可能为 null 或 {@code minecraft:empty}。 */
        public final String fallback;

        Pool(String id, List<Element> templates, String fallback) {
            this.id = id;
            this.templates = templates;
            this.fallback = fallback;
        }

        public int size() {
            return this.templates.size();
        }

        public Element random(Random random) {
            return this.templates.get(random.nextInt(this.templates.size()));
        }

        /** 原版 {@code getShuffledTemplates}:洗牌后的副本。 */
        public List<Element> shuffled(Random random) {
            final List<Element> copy = new ArrayList<Element>(this.templates);
            Collections.shuffle(copy, random);
            return copy;
        }

        /** 池里最高的结构件(原版 {@code getMaxSize},给 expansion hack 用)。 */
        public int maxSize(VillageAssembly.Sizes sizes) {
            int max = 0;
            for (Element element : this.templates) {
                final int[] size = sizes.of(element);
                if (size != null && size[1] > max) {
                    max = size[1];
                }
            }
            return max;
        }
    }

    private static final String ROOT = "village/pools/";

    private final Resources resources;
    private final boolean zombieVariants;
    private final Map<String, Pool> cache = new HashMap<String, Pool>();

    public VillagePools(Resources resources, boolean zombieVariants) {
        this.resources = resources;
        this.zombieVariants = zombieVariants;
    }

    /** 原版 {@code minecraft:empty}:永远取不到东西。 */
    public static Pool empty() {
        return new Pool("minecraft:empty", new ArrayList<Element>(), null);
    }

    /**
     * 取一个池子;资源里没有就返回 null(调用方按原版"池子不存在"处理:跳过这个连接点)。
     */
    public Pool get(String id) {
        if (id == null) {
            return null;
        }
        final String normalized = normalize(id);
        if ("minecraft:empty".equals(normalized)) {
            return empty();
        }
        final Pool cached = this.cache.get(normalized);
        if (cached != null) {
            return cached;
        }
        final String path = ROOT + stripNamespace(normalized) + ".json";
        InputStream in = null;
        try {
            in = this.resources.open(path);
            if (in == null) {
                this.cache.put(normalized, null);
                return null;
            }
            final Pool pool = parse(normalized, in);
            this.cache.put(normalized, pool);
            return pool;
        } catch (Throwable t) {
            this.cache.put(normalized, null);
            return null;
        } finally {
            close(in);
        }
    }

    private Pool parse(String id, InputStream in) throws IOException {
        final Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
        final JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();

        String fallback = null;
        if (root.has("fallback") && root.get("fallback").isJsonPrimitive()) {
            fallback = normalize(root.get("fallback").getAsString());
        }

        final List<Element> expanded = new ArrayList<Element>();
        final JsonArray elements = root.getAsJsonArray("elements");
        if (elements != null) {
            for (JsonElement raw : elements) {
                final JsonObject entry = raw.getAsJsonObject();
                final int weight = entry.has("weight") ? entry.get("weight").getAsInt() : 1;
                final Element element = parseElement(entry.getAsJsonObject("element"));
                if (element == null) {
                    continue;
                }
                // 僵尸村庄的元件:关掉的时候直接丢掉,保证村庄里是活村民
                if (!this.zombieVariants && isZombie(element)) {
                    continue;
                }
                for (int i = 0; i < weight; i++) {
                    expanded.add(element);
                }
            }
        }
        return new Pool(id, expanded, fallback);
    }

    private Element parseElement(JsonObject json) {
        if (json == null) {
            return null;
        }
        final String type = json.has("element_type") ? json.get("element_type").getAsString() : "";
        final boolean rigid = !json.has("projection")
                || "rigid".equals(json.get("projection").getAsString());
        String processors = null;
        if (json.has("processors")) {
            final JsonElement raw = json.get("processors");
            if (raw.isJsonPrimitive()) {
                processors = normalize(raw.getAsString());
            }
            // 内联处理器列表({"processors": [...]})在平原村庄里全是空表,直接当"没有处理器"
        }

        if (type.endsWith("empty_pool_element")) {
            return Element.empty();
        }
        if (type.endsWith("feature_pool_element")) {
            final String feature = json.has("feature") ? normalize(json.get("feature").getAsString()) : null;
            return new Element(null, feature, null, rigid, Collections.<Element>emptyList(), false);
        }
        if (type.endsWith("list_pool_element")) {
            final List<Element> children = new ArrayList<Element>();
            final JsonArray array = json.getAsJsonArray("elements");
            if (array != null) {
                for (JsonElement raw : array) {
                    final Element child = parseElement(raw.getAsJsonObject());
                    if (child != null) {
                        children.add(child);
                    }
                }
            }
            return new Element(null, null, processors, rigid, children, false);
        }
        if (type.endsWith("single_pool_element")) {
            final String location = json.has("location")
                    ? stripNamespace(normalize(json.get("location").getAsString())) : null;
            return new Element(location, null, processors, rigid,
                    Collections.<Element>emptyList(), false);
        }
        return null;
    }

    private static boolean isZombie(Element element) {
        if (element.template != null && element.template.contains("/zombie/")) {
            return true;
        }
        return "minecraft:zombie_plains".equals(element.processors);
    }

    /** 统一成 {@code minecraft:xxx} 形式。 */
    public static String normalize(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        return id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }

    /** 去掉 {@code minecraft:} 前缀。 */
    public static String stripNamespace(String id) {
        if (id == null) {
            return null;
        }
        final int colon = id.indexOf(':');
        return colon < 0 ? id : id.substring(colon + 1);
    }

    private static void close(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
                // 关不掉无所谓
            }
        }
    }
}
