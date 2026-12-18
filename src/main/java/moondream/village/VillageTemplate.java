package moondream.village;

import moondream.nbt.Nbt;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 原版村庄结构件({@code data/minecraft/structures/village/**})。
 *
 * <p>比 {@link moondream.nbt.StructureTemplate}(末地城用)多读两样东西,村庄离不开它们:</p>
 * <ul>
 *   <li><b>方块 NBT</b> —— {@code minecraft:jigsaw} 的连接信息(pool / target / joint / final_state)
 *       和箱子的 {@code LootTable};没有它就没法拼装,箱子也是空的。</li>
 *   <li><b>实体</b> —— 村民、铁傀儡、猫、马、牛、猪、羊都在 {@code entities} 里,
 *       跟着结构件一起刷。</li>
 * </ul>
 */
public final class VillageTemplate {

    /** 结构件里带的一个实体(村民/铁傀儡/动物)。 */
    public static final class EntityInfo {
        /** {@code minecraft:villager} 之类。 */
        public final String id;
        /** 模板局部坐标(以模板最小角为原点,原版 {@code pos} 字段口径)。 */
        public final double x;
        public final double y;
        public final double z;
        /** 完整实体 NBT(取 VillagerData / variant / Color 等)。 */
        public final Map<String, Object> nbt;

        EntityInfo(String id, double x, double y, double z, Map<String, Object> nbt) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.z = z;
            this.nbt = nbt;
        }

        /** 只读一个整数 NBT 字段,没有就返回 {@code fallback}。 */
        public int intTag(String key, int fallback) {
            final Object value = this.nbt.get(key);
            return value instanceof Number ? ((Number) value).intValue() : fallback;
        }

        /** 只读一个字符串 NBT 字段,没有就返回 {@code fallback}。 */
        public String stringTag(String key, String fallback) {
            final Object value = this.nbt.get(key);
            return value instanceof String ? (String) value : fallback;
        }

        /** 读嵌套 compound(比如 {@code VillagerData}),没有就返回 null。 */
        public Map<String, Object> compound(String key) {
            return castMap(this.nbt.get(key));
        }
    }

    /** 模板名,{@code village/plains/houses/plains_small_house_1} 这种(不带 {@code minecraft:} 和 {@code .nbt})。 */
    public final String name;
    public final int sizeX;
    public final int sizeY;
    public final int sizeZ;

    /** 调色板:可以直接交给 {@code Bukkit.createBlockData(...)} 的状态串。 */
    public final String[] palette;

    /**
     * 方块:{@code {x, y, z, stateIndex, nbtIndex}}。
     * {@code nbtIndex < 0} 表示这个方块没有 NBT。
     */
    public final int[][] blocks;

    /** 方块 NBT,{@code blocks[..][4]} 是这里的下标。 */
    public final List<Map<String, Object>> blockNbt;

    /** 结构件自带的实体。 */
    public final List<EntityInfo> entities;

    private VillageTemplate(String name, int sizeX, int sizeY, int sizeZ, String[] palette,
                            int[][] blocks, List<Map<String, Object>> blockNbt, List<EntityInfo> entities) {
        this.name = name;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.palette = palette;
        this.blocks = blocks;
        this.blockNbt = blockNbt;
        this.entities = entities;
    }

    public static VillageTemplate load(String name, InputStream in) throws IOException {
        final Map<String, Object> root = Nbt.read(in);

        final int[] size = toInts(root.get("size"));
        final List<?> paletteList = (List<?>) root.get("palette");
        final List<?> blockList = (List<?>) root.get("blocks");

        final String[] palette = new String[paletteList.size()];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = stateString((Map<?, ?>) paletteList.get(i));
        }

        final int[][] blocks = new int[blockList.size()][];
        final List<Map<String, Object>> blockNbt = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < blocks.length; i++) {
            final Map<?, ?> entry = (Map<?, ?>) blockList.get(i);
            final int[] pos = toInts(entry.get("pos"));
            final int state = ((Number) entry.get("state")).intValue();
            int nbtIndex = -1;
            final Map<String, Object> nbt = castMap(entry.get("nbt"));
            if (nbt != null) {
                blockNbt.add(nbt);
                nbtIndex = blockNbt.size() - 1;
            }
            blocks[i] = new int[]{pos[0], pos[1], pos[2], state, nbtIndex};
        }

        final List<EntityInfo> entities = new ArrayList<EntityInfo>();
        final Object rawEntities = root.get("entities");
        if (rawEntities instanceof List) {
            for (Object raw : (List<?>) rawEntities) {
                final Map<?, ?> entry = (Map<?, ?>) raw;
                final Map<String, Object> nbt = castMap(entry.get("nbt"));
                if (nbt == null) {
                    continue;
                }
                final Object id = nbt.get("id");
                if (!(id instanceof String)) {
                    continue;
                }
                double[] pos = toDoubles(entry.get("pos"));
                if (pos == null) {
                    // 没有 pos 就退回 blockPos(原版也允许)
                    final int[] blockPos = toInts(entry.get("blockPos"));
                    pos = new double[]{blockPos[0] + 0.5D, blockPos[1], blockPos[2] + 0.5D};
                }
                entities.add(new EntityInfo((String) id, pos[0], pos[1], pos[2], nbt));
            }
        }

        return new VillageTemplate(name, size[0], size[1], size[2], palette, blocks, blockNbt, entities);
    }

    /** 旋转后的占地尺寸(x/z 互换)。 */
    public int rotatedSizeX(int rotation) {
        return moondream.nbt.StructureRotation.rotatedSizeX(this.sizeX, this.sizeZ, rotation);
    }

    public int rotatedSizeZ(int rotation) {
        return moondream.nbt.StructureRotation.rotatedSizeZ(this.sizeX, this.sizeZ, rotation);
    }

    /** 把 {Name, Properties} 拼成 {@code "minecraft:oak_stairs[facing=east,half=bottom]"}。 */
    private static String stateString(Map<?, ?> entry) {
        final String name = String.valueOf(entry.get("Name"));
        final Object properties = entry.get("Properties");
        if (!(properties instanceof Map)) {
            return name;
        }
        final Map<?, ?> map = (Map<?, ?>) properties;
        if (map.isEmpty()) {
            return name;
        }
        final StringBuilder builder = new StringBuilder(name).append('[');
        boolean first = true;
        for (Map.Entry<?, ?> property : map.entrySet()) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append(property.getKey()).append('=').append(property.getValue());
        }
        return builder.append(']').toString();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    private static int[] toInts(Object value) {
        if (value instanceof int[]) {
            return (int[]) value;
        }
        final List<?> list = (List<?>) value;
        final int[] result = new int[list.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = ((Number) list.get(i)).intValue();
        }
        return result;
    }

    private static double[] toDoubles(Object value) {
        if (!(value instanceof List)) {
            return null;
        }
        final List<?> list = (List<?>) value;
        final double[] result = new double[list.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = ((Number) list.get(i)).doubleValue();
        }
        return result;
    }

    /** 调试/探针用:把 NBT 里嵌套的 compound 打平成一个字符串。 */
    public static String describe(Map<String, Object> nbt) {
        if (nbt == null) {
            return "{}";
        }
        final Map<String, Object> copy = new LinkedHashMap<String, Object>(nbt);
        return copy.toString();
    }
}
