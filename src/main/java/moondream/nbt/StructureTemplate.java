package moondream.nbt;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 原版结构模板({@code .nbt})。只保留放置需要的三样东西:尺寸、调色板、方块位置。
 *
 * <p>结构文件格式(1.13+):</p>
 * <pre>
 * size:    [x, y, z]
 * palette: [{ Name: "minecraft:purpur_block", Properties?: { facing: "east" } }, ...]
 * blocks:  [{ pos: [x, y, z], state: &lt;palette 下标&gt;, nbt?: {...} }, ...]
 * </pre>
 */
public final class StructureTemplate {

    /** 结构尺寸(x/y/z 方向各多少格)。 */
    public final int sizeX;
    public final int sizeY;
    public final int sizeZ;

    /** 调色板:每一项都是可以直接交给 {@code Bukkit.createBlockData(...)} 的字符串。 */
    public final String[] palette;

    /** 方块:每项 {@code {x, y, z, stateIndex}}。 */
    public final int[][] blocks;

    /** 带方块实体的位置(箱子之类),格式 {@code {x, y, z, stateIndex}}。 */
    public final List<int[]> blockEntities;

    private StructureTemplate(int sizeX, int sizeY, int sizeZ, String[] palette,
                              int[][] blocks, List<int[]> blockEntities) {
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.palette = palette;
        this.blocks = blocks;
        this.blockEntities = blockEntities;
    }

    public static StructureTemplate load(InputStream in) throws IOException {
        final Map<String, Object> root = Nbt.read(in);

        final int[] size = toIntArray(root.get("size"));
        final List<?> paletteList = (List<?>) root.get("palette");
        final List<?> blockList = (List<?>) root.get("blocks");

        final String[] palette = new String[paletteList.size()];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = toStateString((Map<?, ?>) paletteList.get(i));
        }

        final int[][] blocks = new int[blockList.size()][];
        final List<int[]> withData = new ArrayList<int[]>();
        for (int i = 0; i < blocks.length; i++) {
            final Map<?, ?> entry = (Map<?, ?>) blockList.get(i);
            final int[] pos = toIntArray(entry.get("pos"));
            final int state = ((Number) entry.get("state")).intValue();
            blocks[i] = new int[]{pos[0], pos[1], pos[2], state};
            if (entry.get("nbt") != null) {
                withData.add(blocks[i]);
            }
        }

        return new StructureTemplate(size[0], size[1], size[2], palette, blocks, withData);
    }

    /** 把 {Name, Properties} 拼成 {@code "minecraft:purpur_stairs[facing=east,half=bottom]"}。 */
    private static String toStateString(Map<?, ?> entry) {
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

    private static int[] toIntArray(Object value) {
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
}
