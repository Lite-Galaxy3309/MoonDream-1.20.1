package moondream.terrain;

import moondream.MoonDreamPlugin;

/**
 * 决定用哪个地形引擎。
 *
 * <p>{@code terrain.mode: real} 走 {@link NoiseTerrain}(解释 the_moon 的密度函数 JSON);
 * {@code fallback} 直接给简易地形。任何初始化异常都由调用方
 * ({@code MoonChunkGenerator}) 接住并退回 {@link FallbackTerrain}。</p>
 */
public final class TerrainLoader {

    private TerrainLoader() {
    }

    public static MoonTerrain create(MoonDreamPlugin plugin, long seed, int minY, int maxY) {
        final String mode = plugin.getConfig().getString("terrain.mode", "real");

        if (mode != null && "fallback".equalsIgnoreCase(mode.trim())) {
            plugin.getLogger().info("terrain.mode=fallback,使用简易末地石地形。");
            return new FallbackTerrain(seed, minY, maxY);
        }
        return new NoiseTerrain(plugin, seed, minY, maxY);
    }
}
