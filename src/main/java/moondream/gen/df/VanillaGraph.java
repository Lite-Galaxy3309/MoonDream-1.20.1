package moondream.gen.df;

import moondream.gen.noise.BlendedNoise;
import moondream.gen.noise.NormalNoise;
import moondream.gen.noise.NoiseFactory;
import moondream.gen.spline.CubicSpline;
import moondream.gen.spline.SplineValue;

import java.util.HashMap;
import java.util.Map;

/**
 * 原版那些"有名字"的密度函数 —— the_moon 的 JSON 只写了 {@code "minecraft:overworld/factor"}
 * 这样的引用,真正的定义在 {@code NoiseRouterData}(代码)和 {@code TerrainProvider}(样条)里。
 *
 * <p>这里逐行搬过来,只保留 {@code overworld/} 这一套(the_moon 用的是
 * {@code noise_settings} 里 {@code noise_router} 引用 {@code minecraft:overworld/...},
 * 不是 large_biomes / amplified 变体,所以 {@code bl = false}、值变换器全是恒等)。</p>
 *
 * <p><b>没有混合数据这件事很重要</b>:{@code blendAlpha()}/{@code blendOffset()} 在没有旧区块
 * 需要平滑时分别恒为 1 和 0,所以
 * {@code splineWithBlending(x, offset) = lerp(1, offset, x) = x}。
 * 因此下面所有 {@code splineWithBlending} 都直接写成了 {@code flat_cache(cache_2d(x))}。</p>
 *
 * <p>出处:{@code NoiseRouterData.java:81-116, 127-206}、{@code TerrainProvider.java:21-175}。</p>
 */
public final class VanillaGraph {

    /** {@code NoiseRouterData.GLOBAL_OFFSET = -0.50375f} */
    private static final double GLOBAL_OFFSET = -0.50375D;
    /** {@code NoiseRouterData.SURFACE_DENSITY_THRESHOLD} */
    private static final double SURFACE_DENSITY_THRESHOLD = 1.5625D;
    /** {@code NoiseRouterData.CHEESE_NOISE_TARGET = -0.703125} */
    private static final double CHEESE_NOISE_TARGET = -0.703125D;

    /** DimensionType.MIN_Y = -64, MAX_Y = 320 */
    private static final int MIN_Y = -64;
    private static final int MAX_Y = 320;
    /** {@code DimensionType.MIN_Y * 2} / {@code MAX_Y * 2} —— 原版 Y 密度函数的量程 */
    private static final int Y_MIN2 = MIN_Y * 2;
    private static final int Y_MAX2 = MAX_Y * 2;

    private final long seed;
    private final boolean legacyRandomSource;
    private final Map<String, DensityFunction> cache = new HashMap<String, DensityFunction>();

    public VanillaGraph(long seed, boolean legacyRandomSource) {
        this.seed = seed;
        this.legacyRandomSource = legacyRandomSource;
    }

    private NormalNoise noise(String id) {
        return NoiseFactory.normalNoise(this.seed, id, this.legacyRandomSource);
    }

    /**
     * 解析一个 {@code minecraft:...} 引用。第一次用到才构造(这样就算某个分支用不到,
     * 里面缺参数也不会把整棵树搞挂 —— 不过我们尽量把用得到的都补全)。
     */
    public DensityFunction get(String id) {
        DensityFunction resolved = this.cache.get(id);
        if (resolved != null) {
            return resolved;
        }
        resolved = build(id);
        if (resolved == null) {
            throw new IllegalArgumentException("不认识的密度函数引用: " + id
                    + "(VanillaGraph 只实现了 overworld/ 这一套 + zero/y/shift_x/shift_z)");
        }
        this.cache.put(id, resolved);
        return resolved;
    }

    private DensityFunction build(String id) {
        // ---- 基础 ----
        if ("minecraft:zero".equals(id)) {
            return Nodes.zero();
        }
        if ("minecraft:y".equals(id)) {
            // NoiseRouterData.java:80  yClampedGradient(MIN_Y*2, MAX_Y*2, MIN_Y*2, MAX_Y*2)
            return Nodes.yClampedGradient(Y_MIN2, Y_MAX2, Y_MIN2, Y_MAX2);
        }
        if ("minecraft:shift_x".equals(id)) {
            // NoiseRouterData.java:81  flatCache(cache2d(shiftA(SHIFT)))
            return Nodes.flatCache(Nodes.cache2d(Nodes.shiftA(noise("minecraft:offset"))));
        }
        if ("minecraft:shift_z".equals(id)) {
            // NoiseRouterData.java:82
            return Nodes.flatCache(Nodes.cache2d(Nodes.shiftB(noise("minecraft:offset"))));
        }

        // ---- 3D 基础噪声(BlendedNoise,种子来自 fromHashOf("minecraft:terrain")) ----
        if ("minecraft:overworld/base_3d_noise".equals(id)) {
            final BlendedNoise blended = NoiseFactory.blendedNoise(this.seed, this.legacyRandomSource);
            return new DensityFunction() {
                @Override
                public double compute(Evaluator eval, double x, double y, double z) {
                    return blended.sample(x, y, z);
                }

                @Override
                public String toString() {
                    return "blended_noise";
                }
            };
        }

        // ---- 气候 ----
        if ("minecraft:overworld/continents".equals(id)) {
            return Nodes.flatCache(Nodes.shiftedNoise(shiftX(), zero(), shiftZ(), 0.25D, 0.0D,
                    noise("minecraft:continentalness")));
        }
        if ("minecraft:overworld/erosion".equals(id)) {
            return Nodes.flatCache(Nodes.shiftedNoise(shiftX(), zero(), shiftZ(), 0.25D, 0.0D,
                    noise("minecraft:erosion")));
        }
        if ("minecraft:overworld/ridges".equals(id)) {
            return Nodes.flatCache(Nodes.shiftedNoise(shiftX(), zero(), shiftZ(), 0.25D, 0.0D,
                    noise("minecraft:ridge")));
        }
        if ("minecraft:overworld/ridges_folded".equals(id)) {
            return peaksAndValleys(get("minecraft:overworld/ridges"));
        }
        if ("minecraft:overworld/offset".equals(id)) {
            // NoiseRouterData.java:110  splineWithBlending(add(const(-0.50375), spline(overworldOffset)), blendOffset())
            return Nodes.flatCache(Nodes.cache2d(Nodes.add(Nodes.constant(GLOBAL_OFFSET),
                    Nodes.spline(overworldOffset()))));
        }
        if ("minecraft:overworld/factor".equals(id)) {
            return Nodes.flatCache(Nodes.cache2d(Nodes.spline(overworldFactor())));
        }
        if ("minecraft:overworld/jaggedness".equals(id)) {
            return Nodes.flatCache(Nodes.cache2d(Nodes.spline(overworldJaggedness())));
        }
        if ("minecraft:overworld/depth".equals(id)) {
            // NoiseRouterData.java:112  add(yClampedGradient(-64, 320, 1.5, -1.5), offset)
            return Nodes.add(Nodes.yClampedGradient(-64, 320, 1.5D, -1.5D), get("minecraft:overworld/offset"));
        }
        if ("minecraft:overworld/sloped_cheese".equals(id)) {
            // NoiseRouterData.java:113-116
            DensityFunction depth = get("minecraft:overworld/depth");
            DensityFunction jaggedness = get("minecraft:overworld/jaggedness");
            DensityFunction jaggedNoise = Nodes.noise(noise("minecraft:jagged"), 1500.0D, 0.0D);
            DensityFunction jaggedContribution = Nodes.mul(jaggedness, Nodes.mapped(Nodes.Mapped.HALF_NEGATIVE, jaggedNoise));
            DensityFunction gradient = noiseGradientDensity(get("minecraft:overworld/factor"), Nodes.add(depth, jaggedContribution));
            return Nodes.add(gradient, get("minecraft:overworld/base_3d_noise"));
        }

        // ---- 洞穴 ----
        if ("minecraft:overworld/caves/spaghetti_roughness_function".equals(id)) {
            // NoiseRouterData.java:135-139
            DensityFunction roughness = Nodes.noise(noise("minecraft:spaghetti_roughness"), 1.0D, 1.0D);
            DensityFunction modulator = mappedNoise("minecraft:spaghetti_roughness_modulator", 1.0D, 1.0D, 0.0D, -0.1D);
            return Nodes.mul(modulator, Nodes.add(Nodes.mapped(Nodes.Mapped.ABS, roughness), Nodes.constant(-0.4D)));
        }
        if ("minecraft:overworld/caves/spaghetti_2d_thickness_modulator".equals(id)) {
            // NoiseRouterData.java:98  cacheOnce(mappedNoise(SPAGHETTI_2D_THICKNESS, 2.0, 1.0, -0.6, -1.3))
            return mappedNoise("minecraft:spaghetti_2d_thickness", 2.0D, 1.0D, -0.6D, -1.3D);
        }
        if ("minecraft:overworld/caves/spaghetti_2d".equals(id)) {
            // NoiseRouterData.java:177-187
            DensityFunction modulator = Nodes.noise(noise("minecraft:spaghetti_2d_modulator"), 2.0D, 1.0D);
            DensityFunction spaghetti = Nodes.weirdScaledSampler(modulator, noise("minecraft:spaghetti_2d"), true);
            DensityFunction elevation = mappedNoise("minecraft:spaghetti_2d_elevation", 1.0D, 0.0D, -8.0D, 8.0D);
            DensityFunction thickness = get("minecraft:overworld/caves/spaghetti_2d_thickness_modulator");
            DensityFunction horizontal = Nodes.mapped(Nodes.Mapped.ABS,
                    Nodes.add(elevation, Nodes.yClampedGradient(-64, 320, 8.0D, -40.0D)));
            DensityFunction cube = Nodes.mapped(Nodes.Mapped.CUBE, Nodes.add(horizontal, thickness));
            DensityFunction ridge = Nodes.add(spaghetti, Nodes.mul(Nodes.constant(0.083D), thickness));
            return Nodes.clamp(Nodes.max(ridge, cube), -1.0D, 1.0D);
        }
        if ("minecraft:overworld/caves/entrances".equals(id)) {
            // NoiseRouterData.java:141-151
            DensityFunction rarity = Nodes.noise(noise("minecraft:spaghetti_3d_rarity"), 2.0D, 1.0D);
            DensityFunction thickness = mappedNoise("minecraft:spaghetti_3d_thickness", 1.0D, 1.0D, -0.065D, -0.088D);
            DensityFunction spaghetti1 = Nodes.weirdScaledSampler(rarity, noise("minecraft:spaghetti_3d_1"), false);
            DensityFunction spaghetti2 = Nodes.weirdScaledSampler(rarity, noise("minecraft:spaghetti_3d_2"), false);
            DensityFunction combined = Nodes.clamp(
                    Nodes.add(Nodes.max(spaghetti1, spaghetti2), thickness), -1.0D, 1.0D);
            DensityFunction roughness = get("minecraft:overworld/caves/spaghetti_roughness_function");
            DensityFunction entrance = Nodes.noise(noise("minecraft:cave_entrance"), 0.75D, 0.5D);
            DensityFunction shifted = Nodes.add(
                    Nodes.add(entrance, Nodes.constant(0.37D)),
                    Nodes.yClampedGradient(-10, 30, 0.3D, 0.0D));
            return Nodes.min(shifted, Nodes.add(roughness, combined));
        }
        if ("minecraft:overworld/caves/noodle".equals(id)) {
            // NoiseRouterData.java:153-165
            DensityFunction y = get("minecraft:y");
            DensityFunction noodle = yLimitedInterpolatable(y,
                    Nodes.noise(noise("minecraft:noodle"), 1.0D, 1.0D), -60, 320, -1);
            DensityFunction thickness = yLimitedInterpolatable(y,
                    mappedNoise("minecraft:noodle_thickness", 1.0D, 1.0D, -0.05D, -0.1D), -60, 320, 0);
            DensityFunction ridgeA = yLimitedInterpolatable(y,
                    Nodes.noise(noise("minecraft:noodle_ridge_a"), 2.6666666666666665D, 2.6666666666666665D), -60, 320, 0);
            DensityFunction ridgeB = yLimitedInterpolatable(y,
                    Nodes.noise(noise("minecraft:noodle_ridge_b"), 2.6666666666666665D, 2.6666666666666665D), -60, 320, 0);
            DensityFunction ridges = Nodes.mul(Nodes.constant(1.5D),
                    Nodes.max(Nodes.mapped(Nodes.Mapped.ABS, ridgeA), Nodes.mapped(Nodes.Mapped.ABS, ridgeB)));
            return Nodes.rangeChoice(noodle, -1000000.0D, 0.0D,
                    Nodes.constant(64.0D), Nodes.add(thickness, ridges));
        }
        if ("minecraft:overworld/caves/pillars".equals(id)) {
            // NoiseRouterData.java:167-175
            DensityFunction pillar = Nodes.noise(noise("minecraft:pillar"), 25.0D, 0.3D);
            DensityFunction rareness = mappedNoise("minecraft:pillar_rareness", 1.0D, 1.0D, 0.0D, -2.0D);
            DensityFunction thickness = mappedNoise("minecraft:pillar_thickness", 1.0D, 1.0D, 0.0D, 1.1D);
            DensityFunction combined = Nodes.add(Nodes.mul(pillar, Nodes.constant(2.0D)), rareness);
            return Nodes.mul(combined, Nodes.mapped(Nodes.Mapped.CUBE, thickness));
        }

        return null;
    }

    /* ---------------------------------------------------------------- 小工具 */

    private DensityFunction shiftX() {
        return get("minecraft:shift_x");
    }

    private DensityFunction shiftZ() {
        return get("minecraft:shift_z");
    }

    private static DensityFunction zero() {
        return Nodes.zero();
    }

    /** {@code DensityFunctions.mapFromUnitTo}:把 [-1,1] 的噪声线性映到 [min,max]。 */
    private DensityFunction mappedNoise(String noiseId, double xzScale, double yScale, double min, double max) {
        double center = (min + max) * 0.5D;
        double half = (max - min) * 0.5D;
        return Nodes.add(Nodes.constant(center),
                Nodes.mul(Nodes.constant(half), Nodes.noise(noise(noiseId), xzScale, yScale)));
    }

    /** {@code NoiseRouterData.peaksAndValleys} */
    private static DensityFunction peaksAndValleys(DensityFunction ridges) {
        return Nodes.mul(
                Nodes.add(
                        Nodes.mapped(Nodes.Mapped.ABS, Nodes.add(
                                Nodes.mapped(Nodes.Mapped.ABS, ridges), Nodes.constant(-0.6666666666666666D))),
                        Nodes.constant(-0.3333333333333333D)),
                Nodes.constant(-3.0D));
    }

    /** {@code NoiseRouterData.noiseGradientDensity} */
    private static DensityFunction noiseGradientDensity(DensityFunction factor, DensityFunction depth) {
        return Nodes.mul(Nodes.constant(4.0D),
                Nodes.mapped(Nodes.Mapped.QUARTER_NEGATIVE, Nodes.mul(depth, factor)));
    }

    /** {@code NoiseRouterData.yLimitedInterpolatable} */
    private static DensityFunction yLimitedInterpolatable(DensityFunction y, DensityFunction noise,
                                                          int minY, int maxY, int outsideValue) {
        return Nodes.interpolated(Nodes.rangeChoice(y, minY, maxY + 1.0D, noise,
                Nodes.constant(outsideValue)));
    }

    /* ------------------------------------------------- TerrainProvider(样条) */

    private CubicSpline overworldOffset() {
        DensityFunction continents = get("minecraft:overworld/continents");
        DensityFunction erosion = get("minecraft:overworld/erosion");
        DensityFunction ridgesFolded = get("minecraft:overworld/ridges_folded");
        CubicSpline a = buildErosionOffsetSpline(erosion, ridgesFolded, -0.15F, 0.0F, 0.0F, 0.1F, 0.0F, -0.03F, false, false);
        CubicSpline b = buildErosionOffsetSpline(erosion, ridgesFolded, -0.1F, 0.03F, 0.1F, 0.1F, 0.01F, -0.03F, false, false);
        CubicSpline c = buildErosionOffsetSpline(erosion, ridgesFolded, -0.1F, 0.03F, 0.1F, 0.7F, 0.01F, -0.03F, true, true);
        CubicSpline d = buildErosionOffsetSpline(erosion, ridgesFolded, -0.05F, 0.03F, 0.1F, 1.0F, 0.01F, 0.01F, true, true);
        return CubicSpline.builder(continents)
                .addPoint(-1.1F, 0.044F)
                .addPoint(-1.02F, -0.2222F)
                .addPoint(-0.51F, -0.2222F)
                .addPoint(-0.44F, -0.12F)
                .addPoint(-0.18F, -0.12F)
                .addPoint(-0.16F, a)
                .addPoint(-0.15F, a)
                .addPoint(-0.1F, b)
                .addPoint(0.25F, c)
                .addPoint(1.0F, d)
                .build();
    }

    private CubicSpline overworldFactor() {
        DensityFunction continents = get("minecraft:overworld/continents");
        DensityFunction erosion = get("minecraft:overworld/erosion");
        DensityFunction ridges = get("minecraft:overworld/ridges");
        DensityFunction ridgesFolded = get("minecraft:overworld/ridges_folded");
        return CubicSpline.builder(continents)
                .addPoint(-0.19F, 3.95F)
                .addPoint(-0.15F, getErosionFactor(erosion, ridges, ridgesFolded, 6.25F, true))
                .addPoint(-0.1F, getErosionFactor(erosion, ridges, ridgesFolded, 5.47F, true))
                .addPoint(0.03F, getErosionFactor(erosion, ridges, ridgesFolded, 5.08F, true))
                .addPoint(0.06F, getErosionFactor(erosion, ridges, ridgesFolded, 4.69F, false))
                .build();
    }

    private CubicSpline overworldJaggedness() {
        DensityFunction continents = get("minecraft:overworld/continents");
        DensityFunction erosion = get("minecraft:overworld/erosion");
        DensityFunction ridges = get("minecraft:overworld/ridges");
        DensityFunction ridgesFolded = get("minecraft:overworld/ridges_folded");
        return CubicSpline.builder(continents)
                .addPoint(-0.11F, 0.0F)
                .addPoint(0.03F, buildErosionJaggednessSpline(erosion, ridges, ridgesFolded, 1.0F, 0.5F, 0.0F, 0.0F))
                .addPoint(0.65F, buildErosionJaggednessSpline(erosion, ridges, ridgesFolded, 1.0F, 1.0F, 1.0F, 0.0F))
                .build();
    }

    private CubicSpline buildErosionJaggednessSpline(DensityFunction erosion, DensityFunction ridges,
                                                     DensityFunction ridgesFolded,
                                                     float first, float second, float third, float fourth) {
        CubicSpline a = buildRidgeJaggednessSpline(ridges, ridgesFolded, first, third);
        CubicSpline b = buildRidgeJaggednessSpline(ridges, ridgesFolded, second, fourth);
        return CubicSpline.builder(erosion)
                .addPoint(-1.0F, a)
                .addPoint(-0.78F, b)
                .addPoint(-0.5775F, b)
                .addPoint(-0.375F, 0.0F)
                .build();
    }

    private CubicSpline buildRidgeJaggednessSpline(DensityFunction ridges, DensityFunction ridgesFolded,
                                                   float first, float second) {
        float f = peaksAndValleysFloat(0.4F);
        float g = peaksAndValleysFloat(0.56666666F);
        float h = (f + g) / 2.0F;
        CubicSpline.Builder builder = CubicSpline.builder(ridgesFolded);
        builder.addPoint(f, 0.0F);
        builder.addPoint(h, second > 0.0F ? (SplineValue) buildWeirdnessJaggednessSpline(ridges, second) : new CubicSpline.Constant(0.0F));
        builder.addPoint(1.0F, first > 0.0F ? (SplineValue) buildWeirdnessJaggednessSpline(ridges, first) : new CubicSpline.Constant(0.0F));
        return builder.build();
    }

    private CubicSpline buildWeirdnessJaggednessSpline(DensityFunction ridges, float value) {
        float f = 0.63F * value;
        float g = 0.3F * value;
        return CubicSpline.builder(ridges).addPoint(-0.01F, f).addPoint(0.01F, g).build();
    }

    private CubicSpline getErosionFactor(DensityFunction erosion, DensityFunction ridges,
                                         DensityFunction ridgesFolded, float factor, boolean includeRidges) {
        CubicSpline base = CubicSpline.builder(ridges).addPoint(-0.2F, 6.3F).addPoint(0.2F, factor).build();
        CubicSpline.Builder builder = CubicSpline.builder(erosion)
                .addPoint(-0.6F, base)
                .addPoint(-0.5F, CubicSpline.builder(ridges).addPoint(-0.05F, 6.3F).addPoint(0.05F, 2.67F).build())
                .addPoint(-0.35F, base)
                .addPoint(-0.25F, base)
                .addPoint(-0.1F, CubicSpline.builder(ridges).addPoint(-0.05F, 2.67F).addPoint(0.05F, 6.3F).build())
                .addPoint(0.03F, base);
        if (includeRidges) {
            CubicSpline ridgesSpline = CubicSpline.builder(ridges).addPoint(0.0F, factor).addPoint(0.1F, 0.625F).build();
            CubicSpline foldedSpline = CubicSpline.builder(ridgesFolded).addPoint(-0.9F, factor).addPoint(-0.69F, ridgesSpline).build();
            builder.addPoint(0.35F, factor)
                    .addPoint(0.45F, foldedSpline)
                    .addPoint(0.55F, foldedSpline)
                    .addPoint(0.62F, factor);
        } else {
            CubicSpline foldedA = CubicSpline.builder(ridgesFolded).addPoint(-0.7F, base).addPoint(-0.15F, 1.37F).build();
            CubicSpline foldedB = CubicSpline.builder(ridgesFolded).addPoint(0.45F, base).addPoint(0.7F, 1.56F).build();
            builder.addPoint(0.05F, foldedB)
                    .addPoint(0.4F, foldedB)
                    .addPoint(0.45F, foldedA)
                    .addPoint(0.55F, foldedA)
                    .addPoint(0.58F, factor);
        }
        return builder.build();
    }

    private CubicSpline buildErosionOffsetSpline(DensityFunction erosion, DensityFunction ridgesFolded,
                                                 float f, float g, float h, float i,
                                                 float j, float k, boolean bl, boolean bl2) {
        CubicSpline mountain1 = buildMountainRidgeSplineWithPoints(ridgesFolded, lerpFloat(i, 0.6F, 1.5F), bl2);
        CubicSpline mountain2 = buildMountainRidgeSplineWithPoints(ridgesFolded, lerpFloat(i, 0.6F, 1.0F), bl2);
        CubicSpline mountain3 = buildMountainRidgeSplineWithPoints(ridgesFolded, i, bl2);
        CubicSpline ridge1 = ridgeSpline(ridgesFolded, f - 0.15F, 0.5F * i, 0.5F * i, 0.5F * i, 0.6F * i, 0.5F);
        CubicSpline ridge2 = ridgeSpline(ridgesFolded, f, j * i, g * i, 0.5F * i, 0.6F * i, 0.5F);
        CubicSpline ridge3 = ridgeSpline(ridgesFolded, f, j, j, g, h, 0.5F);
        CubicSpline high = CubicSpline.builder(ridgesFolded).addPoint(-1.0F, f).addPoint(-0.4F, ridge3).addPoint(0.0F, h + 0.07F).build();
        CubicSpline last = ridgeSpline(ridgesFolded, -0.02F, k, k, g, h, 0.0F);
        CubicSpline.Builder builder = CubicSpline.builder(erosion)
                .addPoint(-0.85F, mountain1)
                .addPoint(-0.7F, mountain2)
                .addPoint(-0.4F, mountain3)
                .addPoint(-0.35F, ridge1)
                .addPoint(-0.1F, ridge2)
                .addPoint(0.2F, ridge3);
        if (bl) {
            builder.addPoint(0.4F, ridge3).addPoint(0.45F, high).addPoint(0.55F, high).addPoint(0.58F, ridge3);
        }
        builder.addPoint(0.7F, last);
        return builder.build();
    }

    private CubicSpline ridgeSpline(DensityFunction coordinate, float f, float g, float h,
                                    float i, float j, float k) {
        float l = Math.max(0.5F * (g - f), k);
        float m = 5.0F * (h - g);
        return CubicSpline.builder(coordinate)
                .addPoint(-1.0F, f, l)
                .addPoint(-0.4F, g, Math.min(l, m))
                .addPoint(0.0F, h, m)
                .addPoint(0.4F, i, 2.0F * (i - h))
                .addPoint(1.0F, j, 0.7F * (j - i))
                .build();
    }

    private CubicSpline buildMountainRidgeSplineWithPoints(DensityFunction ridgesFolded, float f, boolean bl) {
        CubicSpline.Builder builder = CubicSpline.builder(ridgesFolded);
        float mountainAtMinusOne = mountainContinentalness(-1.0F, f, -0.7F);
        float mountainAtOne = mountainContinentalness(1.0F, f, -0.7F);
        float zeroPoint = calculateMountainRidgeZeroContinentalnessPoint(f);
        if (-0.65F < zeroPoint && zeroPoint < 1.0F) {
            float atMinus065 = mountainContinentalness(-0.65F, f, -0.7F);
            float atMinus075 = mountainContinentalness(-0.75F, f, -0.7F);
            float slope = calculateSlope(mountainAtMinusOne, atMinus075, -1.0F, -0.75F);
            builder.addPoint(-1.0F, mountainAtMinusOne, slope);
            builder.addPoint(-0.75F, atMinus075);
            builder.addPoint(-0.65F, atMinus065);
            float atZero = mountainContinentalness(zeroPoint, f, -0.7F);
            float slope2 = calculateSlope(atZero, mountainAtOne, zeroPoint, 1.0F);
            builder.addPoint(zeroPoint - 0.01F, atZero);
            builder.addPoint(zeroPoint, atZero, slope2);
            builder.addPoint(1.0F, mountainAtOne, slope2);
        } else {
            float slope = calculateSlope(mountainAtMinusOne, mountainAtOne, -1.0F, 1.0F);
            if (bl) {
                builder.addPoint(-1.0F, Math.max(0.2F, mountainAtMinusOne));
                builder.addPoint(0.0F, lerpFloat(0.5F, mountainAtMinusOne, mountainAtOne), slope);
            } else {
                builder.addPoint(-1.0F, mountainAtMinusOne, slope);
            }
            builder.addPoint(1.0F, mountainAtOne, slope);
        }
        return builder.build();
    }

    private static float mountainContinentalness(float continentalness, float factor, float threshold) {
        float f = 1.0F - (1.0F - factor) * 0.5F;
        float g = 0.5F * (1.0F - factor);
        float h = (continentalness + 1.17F) * 0.46082947F;
        float i = h * f - g;
        if (continentalness < threshold) {
            return Math.max(i, -0.2222F);
        }
        return Math.max(i, 0.0F);
    }

    private static float calculateMountainRidgeZeroContinentalnessPoint(float factor) {
        float f = 1.0F - (1.0F - factor) * 0.5F;
        float g = 0.5F * (1.0F - factor);
        return g / (0.46082947F * f) - 1.17F;
    }

    private static float calculateSlope(float from, float to, float fromX, float toX) {
        return (to - from) / (toX - fromX);
    }

    private static float lerpFloat(float delta, float start, float end) {
        return start + delta * (end - start);
    }

    /** {@code NoiseRouterData.peaksAndValleys(float)} */
    private static float peaksAndValleysFloat(float value) {
        return -(Math.abs(Math.abs(value) - 0.6666667F) - 0.33333334F) * 3.0F;
    }
}
