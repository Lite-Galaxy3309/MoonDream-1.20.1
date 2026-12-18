package moondream.terrain;

import moondream.gen.df.DensityFunction;
import moondream.gen.df.Evaluator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 愚人节月球上的环形山,照 {@code CraterFeature}(23w13a_or_b) 的球体裁剪抄的。
 *
 * <h2>原版算法</h2>
 * <pre>
 * n  = radius (UniformInt)          // mega 32..48 / large 12..15 / small 4..7
 * n2 = depth  (UniformInt)          //       8..16        3..5          2..3
 * if (n2 &gt; n) return;
 * n3 = (n2*n2 + n*n) / (2*n2)       // 球半径
 * center = 地表方块 + (n3 - n2)
 * 球内(且原来不是空气)的方块 → 空气
 * </pre>
 *
 * <h2>为什么不像原版那样"直接写空气"</h2>
 * 旧实现每挖一个坑就往 {@code ChunkData} 里写一堆 AIR。区块本来就是空气,
 * 这些写操作纯浪费 —— 一个 large 坑能写一两万次,每个区块都要来一遍,区块加载就明显变慢。
 * 现在改成:先把影响本区块的坑收集成 {@link Crater},填地形时<b>跳过</b>被挖掉的格子,
 * 一次 AIR 都不用写。
 *
 * <p>另外坑心的地表高度会被周围很多区块重复用到,所以用 {@code surfaceCache} 缓存,
 * 否则每用一次就要重建一次 1225 点的密度网格。</p>
 */
final class Craters {

    private static final int SEARCH_RADIUS_CHUNKS = 5;

    private Craters() {
    }

    /** 一个已经定位好的坑。 */
    static final class Crater {
        private final int centerX;
        private final int centerY;
        private final int centerZ;
        private final int sphere;
        private final double radiusSquared;

        Crater(int centerX, int centerY, int centerZ, int sphere) {
            this.centerX = centerX;
            this.centerY = centerY;
            this.centerZ = centerZ;
            this.sphere = sphere;
            this.radiusSquared = (double) sphere * sphere;
        }

        /** 这一列(x,z)会不会被这个坑影响。 */
        boolean intersectsColumn(int x, int z) {
            final double dx = x - this.centerX;
            final double dz = z - this.centerZ;
            return dx * dx + dz * dz < this.radiusSquared;
        }

        /** (x,y,z) 是否在球内 —— 在球内就是要被挖掉(变空气)的。 */
        boolean contains(int x, int y, int z) {
            final double dx = x - this.centerX;
            final double dy = y - this.centerY;
            final double dz = z - this.centerZ;
            return dx * dx + dy * dy + dz * dz < this.radiusSquared;
        }

        int lowestY() {
            return this.centerY - this.sphere;
        }

        int highestY() {
            return this.centerY + this.sphere;
        }
    }

    /**
     * 收集影响 (chunkX, chunkZ) 的所有环形山。
     *
     * @param surfaceCache 坑心地表高度缓存(key = x,z),跨区块复用;可以为 null
     */
    static List<Crater> collect(int chunkX, int chunkZ, long seed, DensityFunction density,
                                int minY, int maxY, double smallChance, double largeChance,
                                double megaChance, Map<Long, Integer> surfaceCache) {
        final List<Crater> craters = new ArrayList<Crater>();
        final int baseX = chunkX << 4;
        final int baseZ = chunkZ << 4;

        for (int mx = chunkX - SEARCH_RADIUS_CHUNKS; mx <= chunkX + SEARCH_RADIUS_CHUNKS; mx++) {
            for (int mz = chunkZ - SEARCH_RADIUS_CHUNKS; mz <= chunkZ + SEARCH_RADIUS_CHUNKS; mz++) {
                final Random random = new Random(mix(seed, mx, mz));
                // 顺序固定(mega → large → small),保证同一区块每次生成的坑一样
                if (random.nextDouble() < megaChance) {
                    add(random, 32, 48, 8, 16, mx, mz, baseX, baseZ, density, minY, maxY, surfaceCache, craters);
                }
                if (random.nextDouble() < largeChance) {
                    add(random, 12, 15, 3, 5, mx, mz, baseX, baseZ, density, minY, maxY, surfaceCache, craters);
                }
                if (random.nextDouble() < smallChance) {
                    add(random, 4, 7, 2, 3, mx, mz, baseX, baseZ, density, minY, maxY, surfaceCache, craters);
                }
            }
        }
        return craters;
    }

    private static void add(Random random, int radiusMin, int radiusMax, int depthMin, int depthMax,
                            int chunkX, int chunkZ, int baseX, int baseZ, DensityFunction density,
                            int minY, int maxY, Map<Long, Integer> surfaceCache, List<Crater> out) {
        final int radius = radiusMin + random.nextInt(radiusMax - radiusMin + 1);
        final int depth = depthMin + random.nextInt(depthMax - depthMin + 1);
        if (depth > radius) {
            return;
        }
        final int centerX = (chunkX << 4) + random.nextInt(16);
        final int centerZ = (chunkZ << 4) + random.nextInt(16);
        final int sphere = (depth * depth + radius * radius) / (2 * depth);

        // 粗筛:球在水平方向根本够不到这个区块就直接跳过,
        // 免得为了远处的坑去算地表(算一次要重建 1225 点密度网格)。
        final int reach = sphere + 1;
        if (centerX + reach < baseX || centerX - reach > baseX + 15
                || centerZ + reach < baseZ || centerZ - reach > baseZ + 15) {
            return;
        }

        final int ground = surfaceAt(centerX, centerZ, density, minY, maxY, surfaceCache);
        if (ground <= minY + 1) {
            return;
        }
        final int centerY = ground + sphere - depth;
        if (centerY + reach < minY || centerY - reach > maxY) {
            return;
        }
        out.add(new Crater(centerX, centerY, centerZ, sphere));
    }

    /** 该列地表(密度 &gt; 0 的最高点)。同一个坑心会被很多区块用到,所以走缓存。 */
    private static int surfaceAt(int x, int z, DensityFunction density, int minY, int maxY,
                                 Map<Long, Integer> cache) {
        final long key = ((long) x << 32) ^ (z & 0xFFFFFFFFL);
        if (cache != null) {
            final Integer cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
        }
        final Evaluator evaluator = new Evaluator(x & ~15, z & ~15, minY, maxY);
        // 只要一个高度,不需要 5x5x49 插值网格(建一次要 1225 次深层求值)
        evaluator.directSampling = true;
        int result = minY;
        for (int y = maxY - 1; y >= minY; y--) {
            if (density.compute(evaluator, x, y, z) > 0.0D) {
                result = y;
                break;
            }
        }
        if (cache != null) {
            if (cache.size() > 20000) {   // 怕长时间跑无限增长
                cache.clear();
            }
            cache.put(key, result);
        }
        return result;
    }

    private static long mix(long seed, int chunkX, int chunkZ) {
        long h = seed ^ ((long) chunkX * 0x9E3779B97F4A7C15L) ^ ((long) chunkZ * 0xC2B2AE3D27D4EB4FL) ^ 0x5DEECE66DL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }
}
