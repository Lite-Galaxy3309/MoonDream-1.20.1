package moondream.gen.noise;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 原版噪声参数表,由 {@code NoiseData.java} / {@code Noises.java} (23w13a_or_b) 机械抽取生成。
 *
 * <p>{@code NoiseData.register(ctx, KEY, firstOctave, amplitude0, rest...)} 的语义是
 * {@code NoiseParameters(firstOctave, amplitude0, rest...)}。{@code new double[0]} 表示没有额外振幅。</p>
 *
 * <p>注意 {@code Noises.SHIFT} 的 id 是 <b>minecraft:offset</b>(不是 shift),参数来自
 * {@code NoiseData.DEFAULT_SHIFT = NoiseParameters(-3, 1.0, 1.0, 1.0, 0.0)}。</p>
 */
public final class VanillaNoises {

    private static final Map<String, NormalNoise.NoiseParameters> PARAMETERS;

    static {
        Map<String, NormalNoise.NoiseParameters> map = new LinkedHashMap<String, NormalNoise.NoiseParameters>();
        map.put("minecraft:ridge", params(-7, 1.0, 2.0, 1.0, 0.0, 0.0, 0.0));
        map.put("minecraft:aquifer_barrier", params(-3, 1.0, 0));
        map.put("minecraft:aquifer_fluid_level_floodedness", params(-7, 1.0, 0));
        map.put("minecraft:aquifer_lava", params(-1, 1.0, 0));
        map.put("minecraft:aquifer_fluid_level_spread", params(-5, 1.0, 0));
        map.put("minecraft:pillar", params(-7, 1.0, 1.0));
        map.put("minecraft:pillar_rareness", params(-8, 1.0, 0));
        map.put("minecraft:pillar_thickness", params(-8, 1.0, 0));
        map.put("minecraft:spaghetti_2d", params(-7, 1.0, 0));
        map.put("minecraft:spaghetti_2d_elevation", params(-8, 1.0, 0));
        map.put("minecraft:spaghetti_2d_modulator", params(-11, 1.0, 0));
        map.put("minecraft:spaghetti_2d_thickness", params(-11, 1.0, 0));
        map.put("minecraft:spaghetti_3d_1", params(-7, 1.0, 0));
        map.put("minecraft:spaghetti_3d_2", params(-7, 1.0, 0));
        map.put("minecraft:spaghetti_3d_rarity", params(-11, 1.0, 0));
        map.put("minecraft:spaghetti_3d_thickness", params(-8, 1.0, 0));
        map.put("minecraft:spaghetti_roughness", params(-5, 1.0, 0));
        map.put("minecraft:spaghetti_roughness_modulator", params(-8, 1.0, 0));
        map.put("minecraft:cave_entrance", params(-7, 0.4, 0.5, 1.0));
        map.put("minecraft:cave_layer", params(-8, 1.0, 0));
        map.put("minecraft:cave_cheese", params(-8, 0.5, 1.0, 2.0, 1.0, 2.0, 1.0, 0.0, 2.0, 0.0));
        map.put("minecraft:ore_veininess", params(-8, 1.0, 0));
        map.put("minecraft:ore_vein_a", params(-7, 1.0, 0));
        map.put("minecraft:ore_vein_b", params(-7, 1.0, 0));
        map.put("minecraft:ore_gap", params(-5, 1.0, 0));
        map.put("minecraft:noodle", params(-8, 1.0, 0));
        map.put("minecraft:noodle_thickness", params(-8, 1.0, 0));
        map.put("minecraft:noodle_ridge_a", params(-7, 1.0, 0));
        map.put("minecraft:noodle_ridge_b", params(-7, 1.0, 0));
        map.put("minecraft:jagged", params(-16, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:surface", params(-6, 1.0, 1.0, 1.0));
        map.put("minecraft:surface_secondary", params(-6, 1.0, 1.0, 0.0, 1.0));
        map.put("minecraft:clay_bands_offset", params(-8, 1.0, 0));
        map.put("minecraft:badlands_pillar", params(-2, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:badlands_pillar_roof", params(-8, 1.0, 0));
        map.put("minecraft:badlands_surface", params(-6, 1.0, 1.0, 1.0));
        map.put("minecraft:iceberg_pillar", params(-6, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:iceberg_pillar_roof", params(-3, 1.0, 0));
        map.put("minecraft:iceberg_surface", params(-6, 1.0, 1.0, 1.0));
        map.put("minecraft:surface_swamp", params(-2, 1.0, 0));
        map.put("minecraft:calcite", params(-9, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:gravel", params(-8, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:powder_snow", params(-6, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:packed_ice", params(-7, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:ice", params(-4, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:soul_sand_layer", params(-8, 1.0, 1.0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.013333333333333334));
        map.put("minecraft:gravel_layer", params(-8, 1.0, 1.0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.013333333333333334));
        map.put("minecraft:patch", params(-5, 1.0, 0.0, 0.0, 0.0, 0.0, 0.013333333333333334));
        map.put("minecraft:netherrack", params(-3, 1.0, 0.0, 0.0, 0.35));
        map.put("minecraft:nether_wart", params(-3, 1.0, 0.0, 0.0, 0.9));
        map.put("minecraft:nether_state_selector", params(-4, 1.0, 0));
        map.put("minecraft:offset", params(-3,1.0,1.0,1.0,0.0));
        map.put("minecraft:temperature", params(-10, 1.5, 0.0, 1.0, 0.0, 0.0, 0.0));
        map.put("minecraft:vegetation", params(-8, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0));
        map.put("minecraft:continentalness", params(-9, 1.0, 1.0, 2.0, 2.0, 2.0, 1.0, 1.0, 1.0, 1.0));
        map.put("minecraft:erosion", params(-9, 1.0, 1.0, 0.0, 1.0, 1.0));
        PARAMETERS = Collections.unmodifiableMap(map);
    }

    private VanillaNoises() {
    }

    public static NormalNoise.NoiseParameters get(String id) {
        return PARAMETERS.get(id);
    }

    public static Map<String, NormalNoise.NoiseParameters> all() {
        return PARAMETERS;
    }

    private static NormalNoise.NoiseParameters params(int firstOctave, double... amplitudes) {
        return new NormalNoise.NoiseParameters(firstOctave, amplitudes);
    }
}
