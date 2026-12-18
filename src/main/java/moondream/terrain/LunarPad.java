package moondream.terrain;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Fence;

/**
 * 原版 {@code lunar_base} 的着陆平台({@code LunarBaseFeature.place})。
 *
 * <p>原版把平台摆在地表<b>上方</b>(trapdoor→dropper→压力板三层),玩家走过去踩不到压力板;
 * 这里改成"漏斗嵌进地表、压力板就压在地面上",这样走过去就能触发,布局仍是原版那一套:</p>
 * <pre>
 *          末地烛/避雷针
 *   石英台阶  铁栏杆  石英台阶
 *   玄武岩柱  压力板   玄武岩柱      ← 玩家踩这里
 *            漏斗(嵌在地表)          ← 触发后变岩浆
 * </pre>
 */
final class LunarPad {

    private LunarPad() {
    }

    /**
     * 在 (cx, groundY, cz) 放一个着陆平台。{@code groundY} 是<b>地表那一层方块</b>
     * (会被漏斗替换掉)。
     */
    static void place(BlockSink sink, int cx, int groundY, int cz) {
        // 漏斗嵌在地表,压力板在它正上方 —— 玩家走到这里就踩上
        sink.set(cx, groundY, cz, Material.DROPPER);
        sink.set(cx, groundY + 1, cz, Material.LIGHT_WEIGHTED_PRESSURE_PLATE);

        // 四角磨制玄武岩柱(AXIS=X)
        final int[][] corners = {{1, -1}, {-1, -1}, {1, 1}, {-1, 1}};
        for (int[] corner : corners) {
            sink.set(cx + corner[0], groundY + 1, cz + corner[1], axis(Material.POLISHED_BASALT, 'x'));
        }
        // 南北锁链(AXIS=X)
        sink.set(cx, groundY + 1, cz - 1, axis(Material.CHAIN, 'x'));
        sink.set(cx, groundY + 1, cz + 1, axis(Material.CHAIN, 'x'));

        // 南北平滑石英台阶
        sink.set(cx, groundY + 2, cz - 1, Material.SMOOTH_QUARTZ_SLAB);
        sink.set(cx, groundY + 2, cz + 1, Material.SMOOTH_QUARTZ_SLAB);
        // 东西铁栏杆
        sink.set(cx + 1, groundY + 2, cz, bars(BlockFace.WEST));
        sink.set(cx - 1, groundY + 2, cz, bars(BlockFace.EAST));
        // 东侧末地烛、西侧避雷针(FACING=DOWN)
        sink.set(cx + 1, groundY + 3, cz, Material.END_ROD);
        sink.set(cx - 1, groundY + 3, cz, lightningRodDown());
        // 一侧的铁活板门(原版是平台盖板,这里当装饰)
        sink.set(cx + 1, groundY + 1, cz + 1, trapdoor());
    }

    private static BlockData trapdoor() {
        try {
            final BlockData data = Material.IRON_TRAPDOOR.createBlockData();
            if (data instanceof org.bukkit.block.data.type.TrapDoor) {
                ((org.bukkit.block.data.type.TrapDoor) data)
                        .setHalf(org.bukkit.block.data.type.TrapDoor.Half.TOP);
            }
            return data;
        } catch (RuntimeException ex) {
            return Material.IRON_TRAPDOOR.createBlockData();
        }
    }

    private static BlockData axis(Material material, char axis) {
        try {
            final BlockData data = material.createBlockData();
            if (data instanceof Orientable) {
                ((Orientable) data).setAxis(axis == 'x' ? org.bukkit.Axis.X
                        : (axis == 'z' ? org.bukkit.Axis.Z : org.bukkit.Axis.Y));
            }
            return data;
        } catch (RuntimeException ex) {
            return material.createBlockData();
        }
    }

    private static BlockData bars(BlockFace side) {
        final BlockData data = Material.IRON_BARS.createBlockData();
        if (data instanceof Fence) {
            ((Fence) data).setFace(side, true);
        }
        return data;
    }

    private static BlockData lightningRodDown() {
        final BlockData data = Material.LIGHTNING_ROD.createBlockData();
        if (data instanceof Directional) {
            ((Directional) data).setFacing(BlockFace.DOWN);
        }
        return data;
    }
}
