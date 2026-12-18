package moondream.gen.noise;

/**
 * Port of {@code net.minecraft.world.level.levelgen.synth.NormalNoise} (23w13a_or_b).
 *
 * <p>The two Perlin instances are built from the <em>same</em> {@link RandomSource}, in order, and each
 * {@code PerlinNoise.create} takes its own {@code forkPositional()} — that ordering is what makes the
 * second noise the "1.0181268882175227-shifted" twin of the first.</p>
 *
 * <p>Normalisation kept exactly: {@code valueFactor = 0.16666666666666666 / expectedDeviation(max-min)}
 * where {@code min}/{@code max} are the first/last <em>non-zero</em> amplitude indices (computed with
 * raw int arithmetic, including the overflow-to-1 case when every amplitude is zero), and
 * {@code maxValue = (first.maxValue() + second.maxValue()) * valueFactor}.</p>
 */
public final class NormalNoise {
    private static final double INPUT_FACTOR = 1.0181268882175227;
    /** Unused by the computation (vanilla keeps the literal 1/3 inline); retained for fidelity. */
    private static final double TARGET_DEVIATION = 0.3333333333333333;

    private final double valueFactor;
    private final PerlinNoise first;
    private final PerlinNoise second;
    private final double maxValue;
    private final NoiseParameters parameters;

    /** {@code create(RandomSource, int firstOctave, double... amplitudes)} */
    public static NormalNoise create(RandomSource randomSource, int firstOctave, double... amplitudes) {
        return create(randomSource, new NoiseParameters(firstOctave, amplitudes));
    }

    /** {@code create(RandomSource, NoiseParameters)} */
    public static NormalNoise create(RandomSource randomSource, NoiseParameters noiseParameters) {
        return new NormalNoise(randomSource, noiseParameters, true);
    }

    /** {@code createLegacyNetherBiome(RandomSource, NoiseParameters)} — legacy nether biome path. */
    public static NormalNoise createLegacyNetherBiome(RandomSource randomSource, NoiseParameters noiseParameters) {
        return new NormalNoise(randomSource, noiseParameters, false);
    }

    private NormalNoise(RandomSource randomSource, NoiseParameters noiseParameters, boolean usePositionalFactory) {
        int firstOctave = noiseParameters.firstOctave();
        double[] amplitudes = noiseParameters.amplitudesUnsafe();
        this.parameters = noiseParameters;
        if (usePositionalFactory) {
            this.first = PerlinNoise.create(randomSource, firstOctave, amplitudes);
            this.second = PerlinNoise.create(randomSource, firstOctave, amplitudes);
        } else {
            this.first = PerlinNoise.createLegacyForLegacyNetherBiome(randomSource, firstOctave, amplitudes);
            this.second = PerlinNoise.createLegacyForLegacyNetherBiome(randomSource, firstOctave, amplitudes);
        }
        int n2 = Integer.MAX_VALUE;
        int n3 = Integer.MIN_VALUE;
        for (int i = 0; i < amplitudes.length; ++i) {
            double d = amplitudes[i];
            if (d == 0.0) {
                continue;
            }
            n2 = Math.min(n2, i);
            n3 = Math.max(n3, i);
        }
        this.valueFactor = 0.16666666666666666 / expectedDeviation(n3 - n2);
        this.maxValue = (this.first.maxValue() + this.second.maxValue()) * this.valueFactor;
    }

    private static double expectedDeviation(int octaveSpan) {
        return 0.1 * (1.0 + 1.0 / (double) (octaveSpan + 1));
    }

    public double maxValue() {
        return this.maxValue;
    }

    public double getValue(double x, double y, double z) {
        double d4 = x * INPUT_FACTOR;
        double d5 = y * INPUT_FACTOR;
        double d6 = z * INPUT_FACTOR;
        return (this.first.getValue(x, y, z) + this.second.getValue(d4, d5, d6)) * this.valueFactor;
    }

    public NoiseParameters parameters() {
        return this.parameters;
    }

    /**
     * Port of {@code NormalNoise.NoiseParameters}. Vanilla stores a fastutil {@code DoubleList}; this
     * port stores a defensive {@code double[]}. The two constructors mirror the two vanilla overloads:
     * {@code (firstOctave, amplitudes)} and {@code (firstOctave, first, rest...)} where the scalar
     * becomes amplitude 0 (that is how {@code NoiseData.register(...)} builds every registry entry).
     */
    public static final class NoiseParameters {
        private final int firstOctave;
        private final double[] amplitudes;

        public NoiseParameters(int firstOctave, double[] amplitudes) {
            this.firstOctave = firstOctave;
            this.amplitudes = amplitudes.clone();
        }

        public NoiseParameters(int firstOctave, double first, double... rest) {
            this(firstOctave, prepend(first, rest));
        }

        private static double[] prepend(double first, double[] rest) {
            double[] result = new double[rest.length + 1];
            result[0] = first;
            System.arraycopy(rest, 0, result, 1, rest.length);
            return result;
        }

        public int firstOctave() {
            return this.firstOctave;
        }

        public double[] amplitudes() {
            return this.amplitudes.clone();
        }

        /** Internal, non-copying accessor (the port never mutates amplitudes). */
        double[] amplitudesUnsafe() {
            return this.amplitudes;
        }

        @Override
        public String toString() {
            StringBuilder stringBuilder = new StringBuilder("NoiseParameters[firstOctave=").append(this.firstOctave).append(", amplitudes=[");
            for (int i = 0; i < this.amplitudes.length; ++i) {
                if (i > 0) {
                    stringBuilder.append(", ");
                }
                stringBuilder.append(this.amplitudes[i]);
            }
            return stringBuilder.append("]]").toString();
        }
    }
}
