package moondream.terrain;

import org.bukkit.Material;

import java.util.Random;

/**
 * 愚人节 23w13a_or_b 月球上的"铜树"。
 *
 * <p>出处:{@code MoonBaseBuilder}({@code planet/moon} 的 {@code lunar_base} 特性)会用
 * {@code spawnTree} 长出一棵铜树 ——</p>
 * <ul>
 *   <li>树干/树枝:{@code WAXED_COPPER_BLOCK} → {@code WAXED_EXPOSED_COPPER} →
 *       {@code WAXED_WEATHERED_COPPER} → {@code WAXED_OXIDIZED_COPPER}(按氧化程度分段)</li>
 *   <li>叶子:愚人节专属方块 {@code copper_spleaves} —— <b>1.20.1 没有这个方块</b>,
 *       所以默认用 {@code OXIDIZED_COPPER_GRATE}(镂空 + 铜绿),可在
 *       {@code terrain.copper-tree-leaves} 里换成别的(比如 {@code AZALEA_LEAVES})</li>
 * </ul>
 *
 * <p>原版是"分步长出来、树枝带装饰(箱子/末地烛/锁链/灵魂灯笼)"的动画结构,这里做的是
 * 静态一次性生成:主干 + 2~3 根斜枝 + 两团树冠。形态不会和原版逐块一致。</p>
 */
final class CopperTree {

    /** 氧化程度:0 = 崭新,3 = 全铜绿。低位用旧铜,顶端用新铜,视觉上像从地里长上来。 */
    private static final Material[] TRUNK = {
            Material.WAXED_COPPER_BLOCK,
            Material.WAXED_EXPOSED_COPPER,
            Material.WAXED_WEATHERED_COPPER,
            Material.WAXED_OXIDIZED_COPPER,
    };

    private CopperTree() {
    }

    static void build(BlockSink sink, int x, int groundY, int z, Random random,
                      Material leaves, int minY, int maxY) {
        final int height = 5 + random.nextInt(4);

        // 先画树枝和树冠,最后补树干,这样树干不会被叶子盖住
        final int branches = 2 + random.nextInt(2);
        for (int i = 0; i < branches; i++) {
            final int y = groundY + 2 + random.nextInt(Math.max(1, height - 2));
            final int dir = random.nextInt(4);
            final int dx = dir == 0 ? 1 : dir == 1 ? -1 : 0;
            final int dz = dir == 2 ? 1 : dir == 3 ? -1 : 0;
            final int length = 1 + random.nextInt(2);
            for (int step = 1; step <= length; step++) {
                put(sink, x + dx * step, y + step, z + dz * step,
                        TRUNK[Math.min(TRUNK.length - 1, 1 + random.nextInt(2))], minY, maxY);
            }
            canopy(sink, x + dx * length, y + length + 1, z + dz * length, leaves, random, minY, maxY);
        }
        canopy(sink, x, groundY + height, z, leaves, random, minY, maxY);

        // 树干
        for (int i = 1; i <= height; i++) {
            final int rust = clamp(TRUNK.length - 1 - (i * TRUNK.length) / (height + 1), 0, TRUNK.length - 1);
            put(sink, x, groundY + i, z, TRUNK[rust], minY, maxY);
        }
    }

    /** 一团毛茸茸的树冠:中心实、边缘随机稀疏。 */
    private static void canopy(BlockSink sink, int cx, int cy, int cz,
                               Material leaves, Random random, int minY, int maxY) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    final double distance = dx * dx + dz * dz + dy * dy * 1.6D;
                    if (distance > 9.0D) {
                        continue;
                    }
                    if (distance > 5.5D && random.nextDouble() > 0.45D) {
                        continue;
                    }
                    if (distance > 7.5D && random.nextDouble() > 0.25D) {
                        continue;
                    }
                    put(sink, cx + dx, cy + dy, cz + dz, leaves, minY, maxY);
                }
            }
        }
    }

    private static void put(BlockSink sink, int x, int y, int z, Material material, int minY, int maxY) {
        if (x < 0 || x > 15 || z < 0 || z > 15) {
            return;
        }
        if (y <= minY || y >= maxY) {
            return;
        }
        sink.set(x, y, z, material);
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : Math.min(value, max);
    }
}
