package moondream.gen.noise;

/**
 * Port of {@code net.minecraft.world.level.levelgen.LegacyRandomSource} (23w13a_or_b) plus its
 * {@code LegacyPositionalRandomFactory}.
 *
 * <p>Only needed to reproduce the {@code legacy_random_source: true} branch of
 * {@code NoiseGeneratorSettings}: {@code RandomState} then builds its root factory from a
 * {@code LegacyRandomSource}, and {@code NormalNoise}/{@code PerlinNoise} consume it exactly like any
 * other {@link RandomSource}.</p>
 *
 * <p>Dropped: the {@code AtomicLong} + {@code ThreadingDetector} thread-safety machinery (this port is
 * single-threaded; the LCG state transitions are identical), the {@code BitRandomSource} interface
 * (its defaults are folded in below), and {@code setSeed}/{@code nextFloat}/{@code nextBoolean}/
 * {@code nextGaussian}. Note {@code consumeCount} falls through to the {@link RandomSource} default,
 * i.e. N single {@code nextInt()} LCG steps — that is exactly vanilla's behaviour for the legacy
 * source, whereas the xoroshiro source overrides it to N {@code nextLong()} calls.</p>
 */
public final class LegacyRandomSource implements RandomSource {
    private static final long MODULUS_MASK = 0xFFFFFFFFFFFFL;
    private static final long MULTIPLIER = 25214903917L;
    private static final long INCREMENT = 11L;

    private long seed;

    public LegacyRandomSource(long seed) {
        this.setSeed(seed);
    }

    private void setSeed(long seed) {
        this.seed = (seed ^ 0x5DEECE66DL) & MODULUS_MASK;
    }

    /** {@code BitRandomSource.next(int bits)} */
    public int next(int bits) {
        this.seed = this.seed * MULTIPLIER + INCREMENT & MODULUS_MASK;
        return (int) (this.seed >> 48 - bits);
    }

    @Override
    public RandomSource fork() {
        return new LegacyRandomSource(this.nextLong());
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        return new LegacyPositionalRandomFactory(this.nextLong());
    }

    @Override
    public int nextInt() {
        return this.next(32);
    }

    @Override
    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("Bound must be positive");
        }
        if ((bound & bound - 1) == 0) {
            return (int) ((long) bound * (long) this.next(31) >> 31);
        }
        int n2;
        int n3;
        while ((n3 = this.next(31)) - (n2 = n3 % bound) + (bound - 1) < 0) {
        }
        return n2;
    }

    @Override
    public long nextLong() {
        int n = this.next(32);
        int n2 = this.next(32);
        long l = (long) n << 32;
        return l + (long) n2;
    }

    @Override
    public double nextDouble() {
        int n = this.next(26);
        int n2 = this.next(27);
        long l = ((long) n << 27) + (long) n2;
        return (double) l * (double) 1.110223E-16f;
    }

    /** Port of {@code LegacyRandomSource.LegacyPositionalRandomFactory}. */
    public static final class LegacyPositionalRandomFactory implements PositionalRandomFactory {
        private final long seed;

        public LegacyPositionalRandomFactory(long seed) {
            this.seed = seed;
        }

        @Override
        public RandomSource at(int x, int y, int z) {
            long l = NoiseMath.getSeed(x, y, z);
            long l2 = l ^ this.seed;
            return new LegacyRandomSource(l2);
        }

        @Override
        public RandomSource fromHashOf(String name) {
            // Vanilla hashes with String.hashCode() here, NOT MD5.
            int n = name.hashCode();
            return new LegacyRandomSource((long) n ^ this.seed);
        }
    }
}
