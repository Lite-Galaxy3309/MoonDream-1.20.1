package moondream.world;

import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.WorldInfo;

import java.util.Collections;
import java.util.List;

/**
 * 月面只有一个群系(the_moon:moon)。Bukkit 插件注册不了自定义群系,
 * 这里用末地群系代替:没有天气、天色/雾色由主世界维度类型决定。
 *
 * <p>the_moon 的 custom_dimension_type 里 sky_color 是 {@code #78a7ff}、fog_color 是
 * {@code #c0d8ff} —— 正好就是主世界正午的天色和雾色,所以用 NORMAL 维度类型是吻合的。
 * 差的是 skybox(end 的星空)和 ambient_light:0,Bukkit 改不到,这条写进 README。</p>
 */
public final class MoonBiomeProvider extends BiomeProvider {

    private static final List<Biome> BIOMES = Collections.singletonList(Biome.THE_END);

    @Override
    public Biome getBiome(WorldInfo worldInfo, int x, int y, int z) {
        return Biome.THE_END;
    }

    @Override
    public List<Biome> getBiomes(WorldInfo worldInfo) {
        return BIOMES;
    }
}
