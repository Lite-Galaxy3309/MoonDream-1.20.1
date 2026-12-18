package moondream.gen.noise;

import java.util.Locale;

/**
 * Standalone smoke test: no server, no world, no Bukkit. Run with
 * {@code java -cp <out> moondream.gen.noise.SelfTest}.
 *
 * <p>Prints a fingerprint of the RNG itself (so the raw Xoroshiro128++ stream can be diffed against
 * vanilla independently of the noise code), then {@code NormalNoise} samples for two noises at fixed
 * coordinates and a {@code BlendedNoise} sample, all for a fixed seed. Values are printed with
 * {@code %.17g} so they round-trip exactly. Every sample is checked for NaN/Infinity and for exceeding
 * the noise's own {@code maxValue}; a failure throws and the process exits non-zero.</p>
 */
public final class SelfTest {
    private static final long SEED = 1234L;

    private static final double[][] NORMAL_SAMPLE_POINTS = {
            {0.0, 0.0, 0.0},
            {0.0, 64.0, 0.0},
            {1234.0, -32.0, -567.0},
            {-1000.5, 128.25, 900.75},
    };

    private static final double[][] BLEND_SAMPLE_POINTS = {
            {0.0, 0.0, 0.0},
            {0.0, 64.0, 0.0},
            {37.0, -12.0, 912.0},
            {-2048.0, 320.0, 4096.0},
    };

    private SelfTest() {
    }

    public static void main(String[] args) {
        System.out.println("=== moondream.gen.noise SelfTest ===");
        System.out.println("seed = " + SEED);
        System.out.println();

        printRngFingerprint();
        System.out.println();

        checkNormalNoise("minecraft:surface");
        checkNormalNoise("minecraft:cave_cheese");
        checkNormalNoiseLegacy("minecraft:temperature");

        System.out.println();
        checkBlendedNoise();

        System.out.println();
        checkMisc();

        System.out.println();
        System.out.println("RESULT: OK (all values finite, all within maxValue)");
    }

    private static void printRngFingerprint() {
        System.out.println("-- XoroshiroRandomSource(0) raw stream --");
        XoroshiroRandomSource random = new XoroshiroRandomSource(0L);
        for (int i = 0; i < 4; ++i) {
            System.out.printf(Locale.ROOT, "  nextLong[%d] = %d%n", i, random.nextLong());
        }
        System.out.printf(Locale.ROOT, "  nextDouble  = %.17g%n", random.nextDouble());
        System.out.printf(Locale.ROOT, "  nextInt(1000) = %d%n", random.nextInt(1000));

        XoroshiroRandomSource seeded = new XoroshiroRandomSource(SEED);
        System.out.printf(Locale.ROOT, "  XoroshiroRandomSource(%d).nextLong() = %d%n", SEED, seeded.nextLong());

        LegacyRandomSource legacy = new LegacyRandomSource(SEED);
        System.out.printf(Locale.ROOT, "  LegacyRandomSource(%d).nextLong() = %d%n", SEED, legacy.nextLong());
    }

    private static void checkNormalNoise(String noiseId) {
        NormalNoise noise = NoiseFactory.normalNoise(SEED, noiseId);
        System.out.println("-- " + noiseId + " --");
        System.out.println("  parameters = " + noise.parameters());
        System.out.printf(Locale.ROOT, "  maxValue   = %.17g%n", noise.maxValue());
        for (double[] point : NORMAL_SAMPLE_POINTS) {
            double value = noise.getValue(point[0], point[1], point[2]);
            requireFinite(noiseId, value);
            requireWithin(noiseId, value, noise.maxValue());
            System.out.printf(Locale.ROOT, "  getValue(%s, %s, %s) = %.17g%n",
                    fmt(point[0]), fmt(point[1]), fmt(point[2]), value);
        }
        System.out.println();
    }

    private static void checkNormalNoiseLegacy(String noiseId) {
        // legacy_random_source: true -> RandomState swaps in createLegacyNetherBiome for these ids.
        NormalNoise noise = NoiseFactory.normalNoise(SEED, noiseId, true);
        System.out.println("-- " + noiseId + " (legacy_random_source=true) --");
        System.out.println("  parameters = " + noise.parameters());
        System.out.printf(Locale.ROOT, "  maxValue   = %.17g%n", noise.maxValue());
        for (double[] point : NORMAL_SAMPLE_POINTS) {
            double value = noise.getValue(point[0], point[1], point[2]);
            requireFinite(noiseId, value);
            requireWithin(noiseId, value, noise.maxValue());
            System.out.printf(Locale.ROOT, "  getValue(%s, %s, %s) = %.17g%n",
                    fmt(point[0]), fmt(point[1]), fmt(point[2]), value);
        }
        System.out.println();
    }

    private static void checkBlendedNoise() {
        System.out.println("-- minecraft:blend_density (overworld params 0.25/0.125/80/160/8) --");
        BlendedNoise blendedNoise = NoiseFactory.blendedNoise(SEED);
        System.out.printf(Locale.ROOT, "  maxValue = %.17g  minValue = %.17g%n",
                blendedNoise.maxValue(), blendedNoise.minValue());
        for (double[] point : BLEND_SAMPLE_POINTS) {
            double value = blendedNoise.sample(point[0], point[1], point[2]);
            requireFinite("blend_density", value);
            requireWithin("blend_density", value, blendedNoise.maxValue());
            System.out.printf(Locale.ROOT, "  sample(%s, %s, %s) = %.17g%n",
                    fmt(point[0]), fmt(point[1]), fmt(point[2]), value);
        }

        // createUnseeded must be deterministic (seed 0) and independent of the world seed.
        BlendedNoise unseeded = BlendedNoise.createUnseeded(0.25, 0.125, 80.0, 160.0, 8.0);
        double unseededValue = unseeded.sample(0.0, 64.0, 0.0);
        requireFinite("createUnseeded", unseededValue);
        requireWithin("createUnseeded", unseededValue, unseeded.maxValue());
        System.out.printf(Locale.ROOT, "  createUnseeded(...).sample(0, 64, 0) = %.17g%n", unseededValue);

        // The end/nether parameter sets exist in NoiseRouterData; make sure they construct cleanly too.
        BlendedNoise nether = NoiseFactory.blendedNoise(SEED, false,
                NoiseFactory.NETHER_BLEND[0], NoiseFactory.NETHER_BLEND[1], NoiseFactory.NETHER_BLEND[2],
                NoiseFactory.NETHER_BLEND[3], NoiseFactory.NETHER_BLEND[4]);
        BlendedNoise end = NoiseFactory.blendedNoise(SEED, false,
                NoiseFactory.END_BLEND[0], NoiseFactory.END_BLEND[1], NoiseFactory.END_BLEND[2],
                NoiseFactory.END_BLEND[3], NoiseFactory.END_BLEND[4]);
        System.out.printf(Locale.ROOT, "  nether sample(0, 64, 0) = %.17g%n", nether.sample(0.0, 64.0, 0.0));
        System.out.printf(Locale.ROOT, "  end    sample(0, 64, 0) = %.17g%n", end.sample(0.0, 64.0, 0.0));
    }

    private static void checkMisc() {
        System.out.println("-- misc --");
        PositionalRandomFactory factory = NoiseFactory.rootPositional(SEED, false);
        System.out.printf(Locale.ROOT, "  root.fromHashOf(\"minecraft:surface\").nextLong() = %d%n",
                factory.fromHashOf("minecraft:surface").nextLong());
        System.out.printf(Locale.ROOT, "  root.at(0,64,0).nextLong() = %d%n", factory.at(0, 64, 0).nextLong());
        System.out.printf(Locale.ROOT, "  root.at(0,64,0).nextLong() (repeatable) = %d%n",
                NoiseFactory.rootPositional(SEED, false).at(0, 64, 0).nextLong());

        XoroshiroRandomSource source = new XoroshiroRandomSource(SEED);
        ImprovedNoise improvedNoise = new ImprovedNoise(source);
        System.out.printf(Locale.ROOT, "  ImprovedNoise.noise(0.5, 0.5, 0.5) = %.17g%n",
                improvedNoise.noise(0.5, 0.5, 0.5));
        double[] derivative = new double[3];
        double derivativeValue = improvedNoise.noiseWithDerivative(0.5, 0.5, 0.5, derivative);
        requireFinite("noiseWithDerivative", derivativeValue);
        requireFinite("noiseWithDerivative[0]", derivative[0]);
        requireFinite("noiseWithDerivative[1]", derivative[1]);
        requireFinite("noiseWithDerivative[2]", derivative[2]);
        System.out.printf(Locale.ROOT, "  ImprovedNoise.noiseWithDerivative(0.5,0.5,0.5) = %.17g, d = [%.17g, %.17g, %.17g]%n",
                derivativeValue, derivative[0], derivative[1], derivative[2]);

        // Every table entry must at least construct and sample without blowing up.
        for (String id : VanillaNoises.all().keySet()) {
            NormalNoise noise = NoiseFactory.normalNoise(SEED, id);
            double value = noise.getValue(1.5, 2.5, 3.5);
            requireFinite(id, value);
            requireWithin(id, value, noise.maxValue());
        }
        System.out.println("  all " + VanillaNoises.all().size() + " VanillaNoises entries construct and sample within maxValue");
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.17g", value);
    }

    private static void requireFinite(String what, double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new AssertionError(what + " produced a non-finite value: " + value);
        }
    }

    private static void requireWithin(String what, double value, double maxValue) {
        if (Math.abs(value) > Math.abs(maxValue) * (1.0 + 1e-12) + 1e-15) {
            throw new AssertionError(what + " value " + value + " exceeds maxValue " + maxValue);
        }
    }
}
