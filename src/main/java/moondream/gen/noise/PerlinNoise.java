package moondream.gen.noise;

import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Port of {@code net.minecraft.world.level.levelgen.synth.PerlinNoise} (23w13a_or_b).
 *
 * <p>Structural substitutions (behaviour identical): Guava {@code ImmutableList},
 * fastutil {@code DoubleArrayList/DoubleList} and {@code com.mojang.datafixers.util.Pair} are
 * replaced by a plain {@code double[]} + explicit {@code firstOctave}; {@code IntRBTreeSet} (a sorted,
 * deduplicated int set) becomes {@link TreeSet}; {@code parityConfigString} is dropped.</p>
 *
 * <p>Both construction paths are preserved because they consume the {@link RandomSource} very
 * differently:</p>
 * <ul>
 *   <li>{@code usePositionalFactory == true} (all registry noises): one {@code forkPositional()},
 *       then one MD5-derived {@code fromHashOf("octave_" + octave)} per non-zero amplitude — the
 *       parent source is <em>not</em> advanced further.</li>
 *   <li>{@code false} (legacy blended-noise / legacy nether biome): one {@code new ImprovedNoise}
 *       is always built first (consuming 3 doubles + 256 ints) and then octaves are walked
 *       <em>downwards</em> from {@code -firstOctave - 1}, creating or {@code skipOctave}-ing
 *       ({@code consumeCount(262)}) as it goes.</li>
 * </ul>
 */
public final class PerlinNoise {
    private final ImprovedNoise[] noiseLevels;
    private final int firstOctave;
    private final double[] amplitudes;
    private final double lowestFreqValueFactor;
    private final double lowestFreqInputFactor;
    private final double maxValue;

    /** {@code makeAmplitudes} result: the lowest octave plus one amplitude slot per octave. */
    private record Amplitudes(int firstOctave, double[] amplitudes) {
    }

    private static Amplitudes makeAmplitudes(SortedSet<Integer> octaves) {
        if (octaves.isEmpty()) {
            throw new IllegalArgumentException("Need some octaves!");
        }
        int n2 = -octaves.first();
        int n = octaves.last();
        int n3 = n2 + n + 1;
        if (n3 < 1) {
            throw new IllegalArgumentException("Total number of octaves needs to be >= 1");
        }
        double[] amplitudes = new double[n3];
        for (int octave : octaves) {
            amplitudes[octave + n2] = 1.0;
        }
        return new Amplitudes(-n2, amplitudes);
    }

    /** {@code createLegacyForBlendedNoise(RandomSource, IntStream)} — used by {@link BlendedNoise}. */
    public static PerlinNoise createLegacyForBlendedNoise(RandomSource randomSource, IntStream octaves) {
        Amplitudes a = makeAmplitudes(octaves.boxed().collect(Collectors.toCollection(TreeSet::new)));
        return new PerlinNoise(randomSource, a.firstOctave(), a.amplitudes(), false);
    }

    /** {@code createLegacyForLegacyNetherBiome(RandomSource, int, DoubleList)} */
    public static PerlinNoise createLegacyForLegacyNetherBiome(RandomSource randomSource, int firstOctave, double[] amplitudes) {
        return new PerlinNoise(randomSource, firstOctave, amplitudes, false);
    }

    /** {@code create(RandomSource, int, DoubleList)} */
    public static PerlinNoise create(RandomSource randomSource, int firstOctave, double[] amplitudes) {
        return new PerlinNoise(randomSource, firstOctave, amplitudes, true);
    }

    private PerlinNoise(RandomSource randomSource, int firstOctave, double[] amplitudes, boolean usePositionalFactory) {
        this.firstOctave = firstOctave;
        this.amplitudes = amplitudes;
        int n = this.amplitudes.length;
        int n2 = -this.firstOctave;
        this.noiseLevels = new ImprovedNoise[n];
        if (usePositionalFactory) {
            PositionalRandomFactory positionalRandomFactory = randomSource.forkPositional();
            for (int i = 0; i < n; ++i) {
                if (this.amplitudes[i] == 0.0) {
                    continue;
                }
                int octave = this.firstOctave + i;
                this.noiseLevels[i] = new ImprovedNoise(positionalRandomFactory.fromHashOf("octave_" + octave));
            }
        } else {
            double d2;
            // Note: constructed unconditionally in vanilla (and therefore always consumes RNG),
            // even when it ends up unused.
            ImprovedNoise improvedNoise = new ImprovedNoise(randomSource);
            if (n2 >= 0 && n2 < n && (d2 = this.amplitudes[n2]) != 0.0) {
                this.noiseLevels[n2] = improvedNoise;
            }
            for (int i = n2 - 1; i >= 0; --i) {
                if (i < n) {
                    double d3 = this.amplitudes[i];
                    if (d3 != 0.0) {
                        this.noiseLevels[i] = new ImprovedNoise(randomSource);
                        continue;
                    }
                    skipOctave(randomSource);
                    continue;
                }
                skipOctave(randomSource);
            }
            if (countNonNull(this.noiseLevels) != countNonZero(this.amplitudes)) {
                throw new IllegalStateException("Failed to create correct number of noise levels for given non-zero amplitudes");
            }
            if (n2 < n - 1) {
                throw new IllegalArgumentException("Positive octaves are temporarily disabled");
            }
        }
        this.lowestFreqInputFactor = Math.pow(2.0, -n2);
        this.lowestFreqValueFactor = Math.pow(2.0, n - 1) / (Math.pow(2.0, n) - 1.0);
        this.maxValue = this.edgeValue(2.0);
    }

    private static int countNonNull(ImprovedNoise[] values) {
        int count = 0;
        for (ImprovedNoise value : values) {
            if (value != null) {
                ++count;
            }
        }
        return count;
    }

    private static int countNonZero(double[] values) {
        int count = 0;
        for (double value : values) {
            if (value != 0.0) {
                ++count;
            }
        }
        return count;
    }

    private static void skipOctave(RandomSource randomSource) {
        randomSource.consumeCount(262);
    }

    public double getValue(double x, double y, double z) {
        return this.getValue(x, y, z, 0.0, 0.0, false);
    }

    /** {@code getValue(double,double,double,double,double,boolean)} — {@code yScale}/{@code yMax} + y-flip. */
    public double getValue(double x, double y, double z, double yScale, double yMax, boolean flipY) {
        double d6 = 0.0;
        double d7 = this.lowestFreqInputFactor;
        double d8 = this.lowestFreqValueFactor;
        for (int i = 0; i < this.noiseLevels.length; ++i) {
            ImprovedNoise improvedNoise = this.noiseLevels[i];
            if (improvedNoise != null) {
                double d9 = improvedNoise.noise(
                        wrap(x * d7),
                        flipY ? -improvedNoise.yo : wrap(y * d7),
                        wrap(z * d7),
                        yScale * d7,
                        yMax * d7);
                d6 += this.amplitudes[i] * d9 * d8;
            }
            d7 *= 2.0;
            d8 /= 2.0;
        }
        return d6;
    }

    public double maxValue() {
        return this.maxValue;
    }

    public double maxBrokenValue(double scale) {
        return this.edgeValue(scale + 2.0);
    }

    private double edgeValue(double scale) {
        double d2 = 0.0;
        double d3 = this.lowestFreqValueFactor;
        for (int i = 0; i < this.noiseLevels.length; ++i) {
            ImprovedNoise improvedNoise = this.noiseLevels[i];
            if (improvedNoise != null) {
                d2 += this.amplitudes[i] * scale * d3;
            }
            d3 /= 2.0;
        }
        return d2;
    }

    /** {@code getOctaveNoise(int)} — index 0 is the <em>highest</em> octave (the array is reversed). */
    public ImprovedNoise getOctaveNoise(int index) {
        return this.noiseLevels[this.noiseLevels.length - 1 - index];
    }

    public static double wrap(double coordinate) {
        return coordinate - (double) NoiseMath.lfloor(coordinate / 3.3554432E7 + 0.5) * 3.3554432E7;
    }

    public int firstOctave() {
        return this.firstOctave;
    }

    public double[] amplitudes() {
        return this.amplitudes.clone();
    }
}
