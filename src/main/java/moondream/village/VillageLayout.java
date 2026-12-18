package moondream.village;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 把拼装结果({@link VillageAssembly.Piece})展开成"要写哪些方块、刷哪些实体"。
 *
 * <p>这一步对应原版 {@code StructureTemplate#placeInWorld} + {@code GravityProcessor}
 * + {@code JigsawReplacementProcessor} 三件事,但产出的是数据而不是直接写世界 ——
 * 这样离线探针也能检查拼装/对齐,插件只负责照着写。</p>
 *
 * <h2>三个容易出错的点</h2>
 * <ol>
 *   <li><b>jigsaw 方块不能留着</b>:原版用 {@code final_state} 把它换掉
 *       ({@code structure_void} 表示"删掉")。留着的话房子墙上会出现紫色拼图方块。</li>
 *   <li><b>街道要逐列贴地</b>({@code terrain_matching}):每格 y 都取
 *       "该列地表 + 局部 y",这样路才会跟着地形起伏,而不是悬空或埋进山里。</li>
 *   <li><b>贴墙/悬挂的方块最后放</b>:火把、灯笼、告示牌先放会因为没有依附方块被服务器弹掉。</li>
 * </ol>
 */
public final class VillageLayout {

    /** 取"该列地表 + 1"(原版 WORLD_SURFACE_WG)。 */
    public interface Heights {
        int firstFreeHeight(int x, int z);
    }

    /** 一个要写的方块。 */
    public static final class Block {
        public final int x;
        public final int y;
        public final int z;
        /** 已经旋转好的状态串。 */
        public final String state;
        /** 方块 NBT(箱子战利品表、告示牌文字等),没有就是 null。 */
        public final Map<String, Object> nbt;

        Block(int x, int y, int z, String state, Map<String, Object> nbt) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.state = state;
            this.nbt = nbt;
        }

        public boolean air() {
            return "minecraft:air".equals(this.state) || "minecraft:cave_air".equals(this.state)
                    || "minecraft:void_air".equals(this.state);
        }

        @Override
        public String toString() {
            return this.state + "@" + this.x + "," + this.y + "," + this.z;
        }
    }

    /** 一个要刷的实体。 */
    public static final class Entity {
        public final String id;
        public final double x;
        public final double y;
        public final double z;
        public final Map<String, Object> nbt;

        Entity(String id, double x, double y, double z, Map<String, Object> nbt) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.z = z;
            this.nbt = nbt;
        }

        @Override
        public String toString() {
            return this.id + "@" + String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", this.x, this.y, this.z);
        }
    }

    /** 一件结构件展开后的全部内容。 */
    public static final class PieceLayout {
        /** 结构方块(先放)。 */
        public final List<Block> structure = new ArrayList<Block>();
        /** 贴墙/悬挂/依附类方块(最后放)。 */
        public final List<Block> attached = new ArrayList<Block>();
        /** 实体(村民、铁傀儡、动物)。 */
        public final List<Entity> entities = new ArrayList<Entity>();

        /** feature 元件的 id(橡树/花/干草堆),没有就是 null。 */
        public String feature;
        public int featureX;
        public int featureY;
        public int featureZ;

        /** 需要垫土的footprint(rigid 件才有)。 */
        public int beardMinX;
        public int beardMinZ;
        public int beardMaxX;
        public int beardMaxZ;
        /** 垫土的目标高度(结构件底面);{@link Integer#MIN_VALUE} 表示不垫。 */
        public int beardBaseY = Integer.MIN_VALUE;

        public int size() {
            return this.structure.size() + this.attached.size();
        }
    }

    private VillageLayout() {
    }

    /** 展开一件。{@code template} 为 null 表示这是个 feature 元件(树/花/干草堆)。 */
    public static PieceLayout build(VillageAssembly.Piece piece, VillageTemplate template, Heights heights) {
        final PieceLayout layout = new PieceLayout();
        final VillagePools.Element element = piece.element;

        if (template == null || element.feature != null) {
            layout.feature = element.feature;
            layout.featureX = piece.x;
            layout.featureY = piece.y;
            layout.featureZ = piece.z;
            return layout;
        }

        final boolean terrainMatching = !element.rigid;
        final int rotation = piece.rotation;
        final int originX = piece.x;
        final int originY = piece.y;
        final int originZ = piece.z;

        for (int[] block : template.blocks) {
            String state = template.palette[block[3]];
            final Map<String, Object> nbt = block[4] < 0 ? null : template.blockNbt.get(block[4]);

            if (state.startsWith("minecraft:jigsaw")) {
                // 原版 JigsawReplacementProcessor:换成 final_state,structure_void 表示删掉
                final String finalState = nbt == null ? "minecraft:air" : stringTag(nbt, "final_state", "minecraft:air");
                if (finalState.startsWith("minecraft:structure_void")) {
                    continue;
                }
                state = finalState;
            } else if (state.startsWith("minecraft:structure_block")
                    || state.startsWith("minecraft:barrier")
                    || state.startsWith("minecraft:structure_void")) {
                continue;
            }

            final int[] xz = moondream.nbt.StructureRotation.rotatePivot(block[0], block[2], rotation);
            final int x = originX + xz[0];
            final int z = originZ + xz[1];
            final int y = terrainMatching
                    ? heights.firstFreeHeight(x, z) - 1 + block[1]
                    : originY + block[1];

            // 处理器(苔石/土径/农作物),和原版一样作用在未旋转的状态上
            state = VillageRules.apply(element.processors, state, x, y, z);
            state = moondream.nbt.StructureRotation.rotateState(state, rotation);

            final Block placed = new Block(x, y, z, state, nbt);
            if (attached(state)) {
                layout.attached.add(placed);
            } else {
                layout.structure.add(placed);
            }
        }

        // 按 y 排序:先地板/墙,再屋顶;贴墙方块反过来(先天花板再灯笼)
        Collections.sort(layout.structure, BY_Y_ASC);
        Collections.sort(layout.attached, BY_Y_DESC);

        // 实体:局部坐标按原版 Vec3 口径旋转,再平移到结构件原点
        for (VillageTemplate.EntityInfo info : template.entities) {
            final double[] rotated = rotateVec(info.x, info.z, rotation);
            layout.entities.add(new Entity(info.id,
                    originX + rotated[0],
                    originY + info.y,
                    originZ + rotated[1],
                    info.nbt));
        }

        // rigid 件:在影子范围内垫一层土,免得房子建在坡上时底下露空(原版 beard_thin)。
        // 影子按"实际写下去的方块"算,而不是结构件包围盒 —— 开了 expansion hack 之后
        // 包围盒会比房子大一圈,照着它垫会在房子外面糊一圈末地石。
        if (!terrainMatching && !layout.structure.isEmpty()) {
            int minX = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            int lowestY = Integer.MAX_VALUE;
            for (Block placed : layout.structure) {
                if (placed.x < minX) {
                    minX = placed.x;
                }
                if (placed.x > maxX) {
                    maxX = placed.x;
                }
                if (placed.z < minZ) {
                    minZ = placed.z;
                }
                if (placed.z > maxZ) {
                    maxZ = placed.z;
                }
                if (placed.y < lowestY) {
                    lowestY = placed.y;
                }
            }
            layout.beardMinX = minX;
            layout.beardMinZ = minZ;
            layout.beardMaxX = maxX;
            layout.beardMaxZ = maxZ;
            // 从最低一块方块的下面开始往下垫
            layout.beardBaseY = lowestY - 1;
        }
        return layout;
    }

    private static final Comparator<Block> BY_Y_ASC = new Comparator<Block>() {
        @Override
        public int compare(Block a, Block b) {
            return Integer.compare(a.y, b.y);
        }
    };

    private static final Comparator<Block> BY_Y_DESC = new Comparator<Block>() {
        @Override
        public int compare(Block a, Block b) {
            return Integer.compare(b.y, a.y);
        }
    };

    /** 需要依附别的方块的块(最后放,免得被服务器弹掉)。 */
    static boolean attached(String state) {
        if (state.contains("wall_torch") || state.contains("wall_sign") || state.contains("wall_banner")
                || state.contains("wall_head") || state.contains("ladder") || state.contains("tripwire_hook")
                || state.contains("wall_hanging_sign")) {
            return true;
        }
        if (state.startsWith("minecraft:lantern") && state.contains("hanging=true")) {
            return true;
        }
        return state.startsWith("minecraft:bell") && state.contains("attachment=ceiling");
    }

    /**
     * 原版 {@code StructureTemplate.transform(Vec3, mirror, rotation, pivot)}(pivot=0)。
     *
     * <p>和方块坐标的旋转差半格:实体坐标是连续的,绕原点转 90° 要补 1 格。</p>
     */
    static double[] rotateVec(double x, double z, int rotation) {
        switch (Math.floorMod(rotation, 4)) {
            case 1:
                return new double[]{-z, x};
            case 2:
                return new double[]{1.0D - x, 1.0D - z};
            case 3:
                return new double[]{z, 1.0D - x};
            default:
                return new double[]{x, z};
        }
    }

    private static String stringTag(Map<String, Object> nbt, String key, String fallback) {
        final Object value = nbt == null ? null : nbt.get(key);
        return value instanceof String ? (String) value : fallback;
    }
}
