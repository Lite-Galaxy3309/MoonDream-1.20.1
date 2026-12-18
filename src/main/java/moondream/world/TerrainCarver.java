package moondream.world;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.Map;

/**
 * 把结构件"占位"范围内的地形挖掉。
 *
 * <h2>为什么需要</h2>
 * <p>原版结构在<b>地形之前</b>生成:结构先写进区块,地形再按密度填,
 * {@code Beardifier} 会在结构的包围盒里把密度减下去 —— 效果就是"结构里一定是空的,
 * 结构底下补出支撑土"。我们在月球上是<b>先有地形,后盖结构</b>,顺序反了,
 * 所以如果只垫土不挖,房子就会整座埋进山坡里。</p>
 *
 * <p>这里补上 {@code Beardifier} 的另一半:结构件地板以上的地形清成空气。
 * 只清末地石(月球的地形材料),不碰岩浆、不碰玩家放的方块。</p>
 */
public final class TerrainCarver {

    private TerrainCarver() {
    }

    /**
     * 挖开一组列:每列从 {@code floor + 1} 清到 {@code topY}(含)。
     *
     * @param floors key = {@code (x &lt;&lt; 32) ^ z},value = 该列的结构地板 y
     * @return 挖掉的方块数
     */
    public static int carveColumns(World world, Map<Long, Integer> floors,
                                   int minX, int minZ, int maxX, int maxZ, int topY) {
        if (floors.isEmpty()) {
            return 0;
        }
        final int worldMin = world.getMinHeight();
        final int worldMax = world.getMaxHeight();
        final int top = Math.min(worldMax - 1, topY);
        int cleared = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                final Integer floor = floors.get(key(x, z));
                if (floor == null) {
                    continue;   // 这一列没有结构件,不动它
                }
                final int from = Math.max(worldMin + 1, floor.intValue() + 1);
                for (int y = from; y <= top; y++) {
                    if (clear(world.getBlockAt(x, y, z))) {
                        cleared++;
                    }
                }
            }
        }
        return cleared;
    }

    /**
     * 挖开一个矩形范围:从 {@code floorY + 1} 清到 {@code topY}(含)。
     *
     * @return 挖掉的方块数
     */
    public static int carveBox(World world, int minX, int minZ, int maxX, int maxZ,
                               int floorY, int topY) {
        final int worldMin = world.getMinHeight();
        final int worldMax = world.getMaxHeight();
        final int from = Math.max(worldMin + 1, floorY + 1);
        final int top = Math.min(worldMax - 1, topY);
        int cleared = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = from; y <= top; y++) {
                    if (clear(world.getBlockAt(x, y, z))) {
                        cleared++;
                    }
                }
            }
        }
        return cleared;
    }

    /** 这一格该不该挖:只挖月球地形(末地石),别的方块一律不碰。 */
    private static boolean clear(Block block) {
        if (block.getType() != Material.END_STONE) {
            return false;
        }
        block.setType(Material.AIR, false);
        return true;
    }

    /**
     * 挖开一个矩形范围:<b>每列一直挖到该列自然地表以上</b>。
     *
     * <p>为什么需要:结构件是按"中心列地面"放的,城延伸几十格,旁边地形更高,
     * 只挖件自己的包围盒的话,件的上半截就埋在土里 —— 看起来像一排墙顶/碎柱子。
     * 这就是"末地城被一刀砍掉一半"的真正原因。</p>
     *
     * <p>地表高度用<b>地形引擎</b>算,不用 {@code getHighestBlockYAt}:
     * 后者会把已经放好的城自己的方块当成地面,越算越高,反而挖不干净。</p>
     *
     * @return 挖掉的方块数
     */
    public static int carveBoxUpToGround(World world, moondream.terrain.NoiseTerrain terrain,
                                         int minX, int minZ, int maxX, int maxZ,
                                         int floorY, int pieceTopY) {
        final int worldMin = world.getMinHeight();
        final int worldMax = world.getMaxHeight();
        int cleared = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                final int ground = terrain != null
                        ? terrain.groundY(x, z)
                        : world.getHighestBlockYAt(x, z);
                // 从"这一列地面之上"开始清,清到件顶(至少到地面以上 2 格)。
                // 地面之上本来不该有末地石,所以这里清掉的正好是:
                //   1) 旧版本垫土垫出来的石柱(从地面直插上天的元凶);
                //   2) 山体高出来、把件的上半截埋住的部分。
                // 绝不往下挖,所以城底下的地形不会被掏空。
                final int top = Math.min(worldMax - 1, Math.max(pieceTopY, ground + 2));
                for (int y = Math.max(worldMin + 1, ground + 1); y <= top; y++) {
                    if (clear(world.getBlockAt(x, y, z))) {
                        cleared++;
                    }
                }
            }
        }
        return cleared;
    }

    private static Long key(int x, int z) {
        return Long.valueOf(((long) x << 32) ^ (z & 0xFFFFFFFFL));
    }
}
