package moondream.terrain;

import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 玩家踩上着陆平台之后,"慢慢长出来"的那部分:着陆器 + 铜树。
 *
 * <h2>为什么先"规划"再分批放</h2>
 * 原版 {@code MoonBaseBuilder(stepDuration=20)} 是每 20 tick 走一步递归分枝,视觉上一截一截长。
 * 我们没法真的在生成器里做多 tick 递归,所以改成:
 * <ol>
 *   <li>用录制用的 {@link BlockSink} 跑一遍 {@link LunarBase},把"最终形态"的每个方块记下来;</li>
 *   <li>插件按固定节奏(默认每 tick 8 块)把它们铺到世界里 —— 看起来就是从着陆器往上长。</li>
 * </ol>
 */
public final class LunarRitual {

    private LunarRitual() {
    }

    /** 规划出来的一块方块。{@code data} 为 null 表示只需要方块类型。 */
    public static final class Step {
        public final int x;
        public final int y;
        public final int z;
        public final Material material;
        public final BlockData data;
        /** 箱子用的战利品表(非箱子为 null)。 */
        public final String table;

        Step(int x, int y, int z, Material material, BlockData data, String table) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.material = material;
            this.data = data;
            this.table = table;
        }
    }

    /**
     * 规划在 (centerX, baseY, centerZ) 上长出来的着陆器 + 铜树(不改世界)。
     *
     * @param baseY 着陆器最低那层的 y(通常是平台上方 2 格)
     */
    public static List<Step> plan(World world, int centerX, int baseY, int centerZ,
                                  long seed, Material leaves, int minY, int maxY) {
        final List<Step> steps = new ArrayList<Step>(512);
        final int chunkX = centerX >> 4;
        final int chunkZ = centerZ >> 4;
        final int baseBlockX = chunkX << 4;
        final int baseBlockZ = chunkZ << 4;

        // LunarBase 用的是"区块内 0..15 的本地坐标 + 每列地表高度",所以先按真实世界填一张
        final int[] surface = new int[256];
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                surface[lx * 16 + lz] = world.getHighestBlockYAt(baseBlockX + lx, baseBlockZ + lz,
                        HeightMap.MOTION_BLOCKING_NO_LEAVES);
            }
        }

        final BlockSink recording = new BlockSink() {
            @Override
            public void set(int x, int y, int z, Material material) {
                steps.add(new Step(baseBlockX + x, y, baseBlockZ + z, material, null, null));
            }

            @Override
            public void set(int x, int y, int z, BlockData data) {
                steps.add(new Step(baseBlockX + x, y, baseBlockZ + z, data.getMaterial(), data, null));
            }

            @Override
            public void chest(int x, int y, int z, boolean lab) {
                steps.add(new Step(baseBlockX + x, y, baseBlockZ + z, Material.CHEST, null,
                        lab ? "moon_lab" : "moon_resuply"));
            }

            @Override
            public boolean isAir(int x, int y, int z) {
                try {
                    return world.getBlockAt(baseBlockX + x, y, baseBlockZ + z).getType() == Material.AIR;
                } catch (Throwable t) {
                    return true;
                }
            }
        };

        LunarBase.build(recording, surface, centerX - baseBlockX, baseY, centerZ - baseBlockZ,
                new Random(seed), leaves, minY, maxY);
        return steps;
    }
}
