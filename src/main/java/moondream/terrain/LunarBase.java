package moondream.terrain;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 愚人节 23w13a_or_b 月球上的 {@code lunar_base}({@code MoonBaseBuilder})。
 *
 * <h2>原版流程</h2>
 * <ol>
 *   <li>{@code expandContraption}:在目标上空 50 格炸一下清场,然后落下着陆器 ——
 *       中心 {@code RAW_COPPER_BLOCK} + {@code WAXED_CUT_COPPER_STAIRS} 四向 + 顶端
 *       {@code WAXED_COPPER_BLOCK};100 tick 后插 4 根 {@code LIGHTNING_ROD},
 *       四个对角放 {@code POLISHED_BASALT} 柱(两根上面加 {@code CHAIN})</li>
 *   <li>200 tick 后从中心上方 2 格开始长铜树({@code spawnTree},递归分枝):
 *       树枝按"累积锈值"取 {@code WAXED_COPPER_BLOCK} → {@code EXPOSED} →
 *       {@code WEATHERED} → {@code OXIDIZED},枝头放 {@code copper_spleaves};</li>
 *   <li>枝头装饰:到地表就放箱子,朝下的枝头随机 {@code END_ROD} /
 *       {@code SOUL_LANTERN} / {@code CHAIN},其余是叶子;树干侧面偶尔挂
 *       {@code POLISHED_BLACKSTONE_BUTTON}。</li>
 * </ol>
 *
 * <h2>本实现的取舍</h2>
 * <ul>
 *   <li>没有 tick,所以直接生成<b>最终形态</b>(着陆器 + 已经长好的树)。</li>
 *   <li><b>潜影盒已按要求剔除</b>:原版"没到地表"的枝头会放 {@code GREEN_SHULKER_BOX},
 *       这里改成叶子。</li>
 *   <li>1.20.1 没有 {@code copper_spleaves},叶子用配置项
 *       {@code terrain.copper-tree-leaves}(默认 {@code OXIDIZED_COPPER})。</li>
 *   <li>{@link BlockSink} 只能写方块类型,写不了 BlockData,所以楼梯/避雷针/按钮
 *       都是默认朝向;箱子也是空的(没法设战利品表)。</li>
 *   <li>整座结构必须落在同一个区块里(生成器是按区块写的),所以限制在 1..14 内。</li>
 * </ul>
 */
final class LunarBase {

    /** 原版 {@code COPPER_BLOCKS} */
    private static final Material[] COPPER = {
            Material.WAXED_COPPER_BLOCK,
            Material.WAXED_EXPOSED_COPPER,
            Material.WAXED_WEATHERED_COPPER,
            Material.WAXED_OXIDIZED_COPPER,
    };

    /** 原版 {@code COPPER_ENDS}(树枝末端用切制变体) */
    private static final Material[] COPPER_END = {
            Material.WAXED_CUT_COPPER,
            Material.WAXED_EXPOSED_CUT_COPPER,
            Material.WAXED_WEATHERED_CUT_COPPER,
            Material.WAXED_OXIDIZED_CUT_COPPER,
    };

    /** 原版 {@code maxBranchDepth = 20};按区块大小收到 4(再深就长到区块外了)。 */
    private static final int MAX_DEPTH = 4;

    /** 一棵树最多写多少个方块 —— 原版靠"3x3x3 空间检查"天然剪枝,这里直接给预算兜底。 */
    private static final int BUDGET = 420;

    /** 树干四个水平侧面,按钮挂在这些方向上。{dx, dz} */
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final BlockSink sink;
    private final int[] surface;
    private final int centerX;
    private final int centerZ;
    private final Random random;
    private final Material leaves;
    private final int minY;
    private final int maxY;
    private final Set<Long> placed = new HashSet<Long>();
    private int budget = BUDGET;

    private LunarBase(BlockSink sink, int[] surface, int centerX, int centerZ,
                      Random random, Material leaves, int minY, int maxY) {
        this.sink = sink;
        this.surface = surface;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.random = random;
        this.leaves = leaves;
        this.minY = minY;
        this.maxY = maxY;
    }

    /**
     * 在 (cx, groundY, cz) 上生成一座完整的月面基地(着陆器 + 铜树)。
     * 调用方要保证 4..11 这个范围内地面是平的。
     */
    static void build(BlockSink sink, int[] surface, int cx, int groundY, int cz,
                      Random random, Material leaves, int minY, int maxY) {
        new LunarBase(sink, surface, cx, cz, random, leaves, minY, maxY).build(groundY);
    }

    private void build(int groundY) {
        // ---- 着陆器 ----
        put(centerX, groundY + 1, centerZ, Material.RAW_COPPER_BLOCK);
        put(centerX, groundY + 2, centerZ, Material.WAXED_COPPER_BLOCK);

        for (int[] dir : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            // 原版:WAXED_CUT_COPPER_STAIRS 朝 branch 外侧的反方向(getValidAttachedState 逻辑)
            putStairs(centerX + dir[0], groundY + 1, centerZ + dir[1], dir);
            putLightningRod(centerX + dir[0], groundY + 3, centerZ + dir[1], dir);
        }
        // 四个对角的磨制玄武岩柱,其中两根上面挂锁链(原版 north-east / south-west)
        int[][] diagonals = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int i = 0; i < diagonals.length; i++) {
            int x = centerX + diagonals[i][0];
            int z = centerZ + diagonals[i][1];
            put(x, groundY + 1, z, Material.POLISHED_BASALT);
            if (i == 0 || i == 3) {
                put(x, groundY + 2, z, Material.CHAIN);
            }
        }

        // ---- 铜树(树根在着陆器顶端) ----
        grow(centerX, groundY + 3, centerZ, 0, 0);
    }

    /** 楼梯:朝外(背靠中心),和原版 {@code setValue(FACING, direction.getOpposite())} 一致。 */
    private void putStairs(int x, int y, int z, int[] dir) {
        if (!canWrite(x, y, z)) {
            return;
        }
        try {
            final org.bukkit.block.data.BlockData data = Material.WAXED_CUT_COPPER_STAIRS.createBlockData();
            if (data instanceof org.bukkit.block.data.Directional) {
                ((org.bukkit.block.data.Directional) data).setFacing(faceOf(dir).getOppositeFace());
            }
            write(x, y, z, data);
        } catch (RuntimeException ex) {
            put(x, y, z, Material.WAXED_CUT_COPPER_STAIRS);
        }
    }

    /** 避雷针:朝外,和原版 {@code LIGHTNING_ROD.setValue(FACING, direction.getOpposite())} 一致。 */
    private void putLightningRod(int x, int y, int z, int[] dir) {
        if (!canWrite(x, y, z)) {
            return;
        }
        try {
            final org.bukkit.block.data.BlockData data = Material.LIGHTNING_ROD.createBlockData();
            if (data instanceof org.bukkit.block.data.Directional) {
                ((org.bukkit.block.data.Directional) data).setFacing(faceOf(dir).getOppositeFace());
            }
            write(x, y, z, data);
        } catch (RuntimeException ex) {
            put(x, y, z, Material.LIGHTNING_ROD);
        }
    }

    /** 树干侧面的按钮:贴在树干上、朝外(原版 decorateTrunk)。 */
    private void putButton(int x, int y, int z, int[] dir) {
        if (!canWrite(x, y, z)) {
            return;
        }
        try {
            final org.bukkit.block.data.BlockData data = Material.POLISHED_BLACKSTONE_BUTTON.createBlockData();
            if (data instanceof org.bukkit.block.data.type.Switch) {
                final org.bukkit.block.data.type.Switch button = (org.bukkit.block.data.type.Switch) data;
                button.setFace(org.bukkit.block.data.type.Switch.Face.WALL);
                button.setFacing(faceOf(dir));
            }
            write(x, y, z, data);
        } catch (RuntimeException ex) {
            put(x, y, z, Material.POLISHED_BLACKSTONE_BUTTON);
        }
    }

    private static org.bukkit.block.BlockFace faceOf(int[] dir) {
        if (dir[0] > 0) {
            return org.bukkit.block.BlockFace.EAST;
        }
        if (dir[0] < 0) {
            return org.bukkit.block.BlockFace.WEST;
        }
        return dir[2] > 0 ? org.bukkit.block.BlockFace.SOUTH : org.bukkit.block.BlockFace.NORTH;
    }

    /**
     * 原版 {@code spawnTree} 的递归分枝。depth 越大越细、越倾向水平/朝下;
     * rustLevel 是累积锈值,决定用哪一级铜。
     */
    private void grow(int x, int y, int z, int depth, int rustLevel) {
        if (depth > MAX_DEPTH) {
            return;
        }
        final List<int[]> directions = possibleDirections(depth);
        if (directions.isEmpty()) {
            canopy(x, y, z);
            return;
        }

        for (int[] dir : directions) {
            final int length = 3 + this.random.nextInt(dir[1] > 0 ? 3 : 4);
            int lastX = x;
            int lastY = y;
            int lastZ = z;
            for (int step = 1; step <= length; step++) {
                final int nx = x + dir[0] * step;
                final int ny = y + dir[1] * step;
                final int nz = z + dir[2] * step;
                if (!inside(nx, nz) || ny <= this.minY || ny >= this.maxY) {
                    break;
                }
                if (!isAir(nx, ny, nz)) {
                    break;
                }
                put(nx, ny, nz, copper(rustLevel + step, step == length));
                lastX = nx;
                lastY = ny;
                lastZ = nz;
                // 原版 decorateTrunk:树干侧面偶尔挂一个磨制黑石按钮
                if (depth == 0 && this.random.nextInt(3) == 0) {
                    final int[] side = SIDES[this.random.nextInt(SIDES.length)];
                    putButton(nx + side[0], ny, nz + side[1], side);
                }
            }

            if (depth >= 3) {
                decorate(lastX, lastY, lastZ, dir);
            }
            if (inside(lastX, lastZ)) {
                grow(lastX, lastY, lastZ, depth + 1, rustLevel + length);
            }
        }
    }

    /** 枝头:到地表放箱子;朝下的枝头随机末地烛/灵魂灯笼/锁链;其余长叶子。 */
    private void decorate(int x, int y, int z, int[] dir) {
        final int ground = this.surface[safeIndex(x, z)];
        if (dir[1] < 0) {
            final int roll = this.random.nextInt(10);
            if (roll == 0) {
                put(x, y, z, Material.END_ROD);
                return;
            }
            if (roll <= 2) {
                put(x, y, z, Material.SOUL_LANTERN);
                return;
            }
            put(x, y, z, Material.CHAIN);
            return;
        }
        if (dir[1] > 0) {
            if (y <= ground + 1) {
                // 落在地表:原版放 CHEST + BuiltInLootTables.MOON_RESUPLY
                chest(x, y, z, false);
            } else {
                // 悬在空中:原版放 GREEN_SHULKER_BOX + MOON_LAB(潜影盒已按要求剔除,改用箱子)
                chest(x, y, z, true);
            }
            return;
        }
        canopy(x, y, z);
    }

    /** 放一个挂好战利品表的箱子(表由 {@link LootPack} 写进世界的数据包提供)。 */
    private void chest(int x, int y, int z, boolean lab) {
        if (this.budget <= 0) {
            return;
        }
        if (!inside(x, z) || y <= this.minY || y >= this.maxY) {
            return;
        }
        this.budget--;
        this.placed.add(key(x, y, z));
        this.sink.chest(x, y, z, lab);
    }

    /** 一团铜叶(原版是沿枝头铺 copper_spleaves)。 */
    private void canopy(int cx, int cy, int cz) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    final int distance = dx * dx + dz * dz + dy * dy * 2;
                    if (distance > 4) {
                        continue;
                    }
                    if (distance > 2 && this.random.nextDouble() > 0.55D) {
                        continue;
                    }
                    final int x = cx + dx;
                    final int y = cy + dy;
                    final int z = cz + dz;
                    if (inside(x, z) && isAir(x, y, z)) {
                        put(x, y, z, this.leaves);
                    }
                }
            }
        }
    }

    /**
     * 原版 {@code getPossibleDirections} 的概率:
     * <pre>
     * f  = depth &lt; 4 ? 1.0 : 2.0/(depth+1)       // 向上
     * f2 = sin(depth*PI/20)                       // 水平
     * f3 = (depth-10)/5                           // 向下(深度 10 起才可能)
     * </pre>
     * 这里 depth 最多 5,所以朝下的分支实际不会出现 —— 和原版前几层一致。
     */
    private List<int[]> possibleDirections(int depth) {
        final float up = depth < 4 ? 1.0F : 2.0F / (depth + 1);
        final float horizontal = (float) Math.sin(depth * Math.PI / 20.0D);
        final float down = (depth - 10) / 5.0F;

        final List<int[]> list = new ArrayList<int[]>();
        if (this.random.nextFloat() < up) {
            list.add(new int[]{0, 1, 0});
        }
        if (this.random.nextFloat() < horizontal) {
            list.add(new int[]{0, 0, -1});
        }
        if (this.random.nextFloat() < horizontal) {
            list.add(new int[]{0, 0, 1});
        }
        if (this.random.nextFloat() < horizontal) {
            list.add(new int[]{1, 0, 0});
        }
        if (this.random.nextFloat() < horizontal) {
            list.add(new int[]{-1, 0, 0});
        }
        if (this.random.nextFloat() < down) {
            list.add(new int[]{0, -1, 0});
        }
        // 原版会先 shuffle 再逐个长;这里限制每层最多 3 根,免得指数爆炸
        java.util.Collections.shuffle(list, this.random);
        return list.size() > 3 ? list.subList(0, 3) : list;
    }

    /** 原版 {@code getBlockBasedOnRustLevel}:&lt;40 / &lt;60 / &lt;80 / 更锈。 */
    private Material copper(int rustLevel, boolean end) {
        final int value = rustLevel + this.random.nextInt(20) - this.random.nextInt(20);
        final Material[] palette = end ? COPPER_END : COPPER;
        if (value < 40) {
            return palette[0];
        }
        if (value < 60) {
            return palette[1];
        }
        if (value < 80) {
            return palette[2];
        }
        return palette[3];
    }

    private boolean isAir(int x, int y, int z) {
        if (y <= this.surface[safeIndex(x, z)]) {
            return false;
        }
        return !this.placed.contains(key(x, y, z));
    }

    private void put(int x, int y, int z, Material material) {
        if (this.budget <= 0) {
            return;
        }
        if (!inside(x, z) || y <= this.minY || y >= this.maxY) {
            return;
        }
        this.budget--;
        this.placed.add(key(x, y, z));
        this.sink.set(x, y, z, material);
    }

    /** 能不能往这一格写(在预算内、在区块内、还是空气)。 */
    private boolean canWrite(int x, int y, int z) {
        return this.budget > 0 && inside(x, z) && y > this.minY && y < this.maxY
                && isAir(x, y, z);
    }

    /** 写一个带 BlockData 的方块(楼梯朝向、避雷针朝向、按钮方向)。 */
    private void write(int x, int y, int z, org.bukkit.block.data.BlockData data) {
        this.budget--;
        this.placed.add(key(x, y, z));
        this.sink.set(x, y, z, data);
    }

    private static boolean inside(int x, int z) {
        return x >= 1 && x <= 14 && z >= 1 && z <= 14;
    }

    private static int safeIndex(int x, int z) {
        final int cx = x < 0 ? 0 : (x > 15 ? 15 : x);
        final int cz = z < 0 ? 0 : (z > 15 ? 15 : z);
        return cx * 16 + cz;
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0xFFL) << 32 | ((long) z & 0xFFL) << 16 | ((long) y & 0xFFFFL);
    }
}
