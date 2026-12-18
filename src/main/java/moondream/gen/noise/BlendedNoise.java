package moondream.gen.noise;

import java.util.stream.IntStream;

/**
 * Port of {@code net.minecraft.world.level.levelgen.synth.BlendedNoise} (23w13a_or_b), i.e. the
 * density function behind {@code minecraft:blend_density} / {@code minecraft:old_blended_noise}.
 *
 * <p><b>Deviation from the task brief, driven by the reference source:</b> in this 23w13a_or_b jar
 * {@code BlendedNoise} has <em>no</em> {@code NoiseSettings} dependency and no
 * {@code minY/height/sizeHorizontal/sizeVertical} fields. Those existed in the 1.18–1.19.2 shape of
 * this class; by 23w13a_or_b it was rewritten around five JSON-driven parameters
 * ({@code xz_scale}, {@code y_scale}, {@code xz_factor}, {@code y_factor},
 * {@code smear_scale_multiplier}) plus {@code createUnseeded(...)}. The port follows the file that is
 * actually in the workspace. Consequently the constructor takes those five doubles instead of
 * {@code NoiseSettings}; {@code xzMultiplier/yMultiplier} (the {@code xCoordScale/yCoordScale}
 * equivalents) and {@code maxValue} are derived exactly as the source derives them.</p>
 *
 * <p>{@code compute(FunctionContext)} is exposed as {@link #sample(double, double, double)}; the body
 * is a line-for-line transcription, including the {@code (main/10 + 1)/2} squash, the early-out
 * booleans for the min/max limit noises, and the final {@code /512} then {@code /128} scaling.</p>
 */
public final class BlendedNoise {
    private final PerlinNoise minLimitNoise;
    private final PerlinNoise maxLimitNoise;
    private final PerlinNoise mainNoise;
    private final double xzMultiplier;
    private final double yMultiplier;
    private final double xzFactor;
    private final double yFactor;
    private final double smearScaleMultiplier;
    private final double maxValue;
    private final double xzScale;
    private final double yScale;

    /** {@code createUnseeded(double xzScale, double yScale, double xzFactor, double yFactor, double smearScaleMultiplier)} */
    public static BlendedNoise createUnseeded(double xzScale, double yScale, double xzFactor, double yFactor, double smearScaleMultiplier) {
        return new BlendedNoise(new XoroshiroRandomSource(0L), xzScale, yScale, xzFactor, yFactor, smearScaleMultiplier);
    }

    private BlendedNoise(PerlinNoise minLimitNoise, PerlinNoise maxLimitNoise, PerlinNoise mainNoise,
                         double xzScale, double yScale, double xzFactor, double yFactor, double smearScaleMultiplier) {
        this.minLimitNoise = minLimitNoise;
        this.maxLimitNoise = maxLimitNoise;
        this.mainNoise = mainNoise;
        this.xzScale = xzScale;
        this.yScale = yScale;
        this.xzFactor = xzFactor;
        this.yFactor = yFactor;
        this.smearScaleMultiplier = smearScaleMultiplier;
        this.xzMultiplier = 684.412 * this.xzScale;
        this.yMultiplier = 684.412 * this.yScale;
        this.maxValue = minLimitNoise.maxBrokenValue(this.yMultiplier);
    }

    /**
     * {@code BlendedNoise(RandomSource, xzScale, yScale, xzFactor, yFactor, smearScaleMultiplier)}.
     * The three {@code PerlinNoise}s are built from the same source in order: 16 octaves (−15..0),
     * 16 octaves (−15..0), then 8 octaves (−7..0).
     */
    public BlendedNoise(RandomSource randomSource, double xzScale, double yScale, double xzFactor, double yFactor, double smearScaleMultiplier) {
        this(PerlinNoise.createLegacyForBlendedNoise(randomSource, IntStream.rangeClosed(-15, 0)),
                PerlinNoise.createLegacyForBlendedNoise(randomSource, IntStream.rangeClosed(-15, 0)),
                PerlinNoise.createLegacyForBlendedNoise(randomSource, IntStream.rangeClosed(-7, 0)),
                xzScale, yScale, xzFactor, yFactor, smearScaleMultiplier);
    }

    /** {@code withNewRandom(RandomSource)} — re-seeds, keeping the five settings. */
    public BlendedNoise withNewRandom(RandomSource randomSource) {
        return new BlendedNoise(randomSource, this.xzScale, this.yScale, this.xzFactor, this.yFactor, this.smearScaleMultiplier);
    }

    /**
     * {@code compute(FunctionContext)}. Pass integer block coordinates: vanilla feeds
     * {@code blockX()/blockY()/blockZ()}.
     */
    public double sample(double blockX, double blockY, double blockZ) {
        double d = blockX * this.xzMultiplier;
        double d2 = blockY * this.yMultiplier;
        double d3 = blockZ * this.xzMultiplier;
        double d4 = d / this.xzFactor;
        double d5 = d2 / this.yFactor;
        double d6 = d3 / this.xzFactor;
        double d7 = this.yMultiplier * this.smearScaleMultiplier;
        double d8 = d7 / this.yFactor;
        double d9 = 0.0;
        double d10 = 0.0;
        double d11 = 0.0;
        double d12 = 1.0;
        for (int i = 0; i < 8; ++i) {
            ImprovedNoise improvedNoise = this.mainNoise.getOctaveNoise(i);
            if (improvedNoise != null) {
                d11 += improvedNoise.noise(PerlinNoise.wrap(d4 * d12), PerlinNoise.wrap(d5 * d12), PerlinNoise.wrap(d6 * d12), d8 * d12, d5 * d12) / d12;
            }
            d12 /= 2.0;
        }
        double d13 = (d11 / 10.0 + 1.0) / 2.0;
        boolean bl2 = d13 >= 1.0;
        boolean bl3 = d13 <= 0.0;
        d12 = 1.0;
        for (int i = 0; i < 16; ++i) {
            ImprovedNoise improvedNoise;
            double d14 = PerlinNoise.wrap(d * d12);
            double d15 = PerlinNoise.wrap(d2 * d12);
            double d16 = PerlinNoise.wrap(d3 * d12);
            double d17 = d7 * d12;
            if (!bl2 && (improvedNoise = this.minLimitNoise.getOctaveNoise(i)) != null) {
                d9 += improvedNoise.noise(d14, d15, d16, d17, d2 * d12) / d12;
            }
            if (!bl3 && (improvedNoise = this.maxLimitNoise.getOctaveNoise(i)) != null) {
                d10 += improvedNoise.noise(d14, d15, d16, d17, d2 * d12) / d12;
            }
            d12 /= 2.0;
        }
        return NoiseMath.clampedLerp(d9 / 512.0, d10 / 512.0, d13) / 128.0;
    }

    public double minValue() {
        return -this.maxValue();
    }

    public double maxValue() {
        return this.maxValue;
    }

    public double xzScale() {
        return this.xzScale;
    }

    public double yScale() {
        return this.yScale;
    }

    public double xzFactor() {
        return this.xzFactor;
    }

    public double yFactor() {
        return this.yFactor;
    }

    public double smearScaleMultiplier() {
        return this.smearScaleMultiplier;
    }
}
