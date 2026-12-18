package moondream.terrain;

import org.bukkit.Material;

/**
 * 兜底地形:两层平滑噪声叠出来的末地石丘陵,底部基岩,运气好能碰到金块。
 *
 * <p>只有在 {@link NoiseTerrain} 初始化或求值抛异常时才会被用到。它不是近似月球,
 * 只是保证世界还能站人、还能挖。</p>
 */
public final class FallbackTerrain implements MoonTerrain {

    private final long seed;
    private final int minY;
    private final int maxY;

    public FallbackTerrain(long seed, int minY, int maxY) {
        this.seed = seed;
        this.minY = minY;
        this.maxY = maxY;
    }

    @Override
    public String describe() {
        return "fallback(简易末地石丘陵)";
    }

    @Override
    public void generate(int chunkX, int chunkZ, BlockSink sink) {
        final int baseX = chunkX << 4;
        final int baseZ = chunkZ << 4;

        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = baseX + lx;
                int z = baseZ + lz;

                double big = valueNoise(x * 0.0125D, z * 0.0125D, 0x5DEECE66DL);
                double small = valueNoise(x * 0.05D, z * 0.05D, 0x9E3779B97F4A7C15L);
                int height = (int) Math.round(64.0D + (big - 0.5D) * 26.0D + (small - 0.5D) * 8.0D);

                if (height < this.minY + 2) {
                    height = this.minY + 2;
                }
                if (height > this.maxY - 2) {
                    height = this.maxY - 2;
                }

                for (int y = this.minY; y <= height; y++) {
                    Material material;
                    if (y <= this.minY + 3) {
                        material = Material.BEDROCK;
                    } else {
                        material = Material.END_STONE;
                    }
                    sink.set(lx, y, lz, material);
                }
            }
        }

        // 金块:低概率、小团(最多 5 块),和 NoiseTerrain 保持一致的口径。
        long h = mix(this.seed ^ (chunkX * 341873128712L) ^ (chunkZ * 132897987541L));
        if (Math.floorMod(h, 100L) < 12L) {
            int size = 1 + (int) Math.floorMod(h >>> 8, 5L);
            int lx = (int) Math.floorMod(h >>> 16, 16L);
            int lz = (int) Math.floorMod(h >>> 24, 16L);
            int y = this.minY + 4 + (int) Math.floorMod(h >>> 32, Math.max(1, 50 - this.minY));
            for (int i = 0; i < size && y < this.maxY; i++) {
                sink.set(lx, y, lz, Material.GOLD_BLOCK);
                lx = (lx + (int) Math.floorMod(h >>> (40 + i), 3L) - 1 + 16) & 15;
                lz = (lz + (int) Math.floorMod(h >>> (44 + i), 3L) - 1 + 16) & 15;
                y += 1;
            }
        }
    }

    /* --------------------------------------------------------------- 噪声辅助 */

    private double valueNoise(double x, double z, long salt) {
        int x0 = (int) Math.floor(x);
        int z0 = (int) Math.floor(z);
        double fx = x - x0;
        double fz = z - z0;
        double u = fx * fx * (3.0D - 2.0D * fx);
        double v = fz * fz * (3.0D - 2.0D * fz);

        double n00 = hash01(x0, z0, salt);
        double n10 = hash01(x0 + 1, z0, salt);
        double n01 = hash01(x0, z0 + 1, salt);
        double n11 = hash01(x0 + 1, z0 + 1, salt);

        double a = n00 + (n10 - n00) * u;
        double b = n01 + (n11 - n01) * u;
        return a + (b - a) * v;
    }

    private double hash01(int x, int z, long salt) {
        long h = mix(this.seed + salt + x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL);
        return ((h >>> 11) & 0x1FFFFFFFFFFFFFL) / (double) (1L << 53);
    }

    private static long mix(long value) {
        long h = value;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }
}
