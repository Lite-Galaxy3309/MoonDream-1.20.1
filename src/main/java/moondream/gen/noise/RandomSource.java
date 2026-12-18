package moondream.gen.noise;

/**
 * Trimmed port of {@code net.minecraft.util.RandomSource} (23w13a_or_b) covering only what the noise
 * pipeline actually calls.
 *
 * <p>Dropped relative to the vanilla interface: {@code setSeed}, {@code nextFloat},
 * {@code nextBoolean}, {@code nextGaussian}, {@code triangle}, {@code nextIntBetweenInclusive},
 * {@code nextInt(origin, bound)}, the {@code GAUSSIAN_SPREAD_FACTOR} constant and the static
 * factory methods ({@code create()}, {@code create(long)}, ...), which pull in
 * {@code LegacyRandomSource}/{@code SingleThreadedRandomSource}/netty. {@code createThreadSafe} and
 * the {@code forkPositional()} return type were also normalised onto this package's
 * {@link PositionalRandomFactory}.</p>
 */
public interface RandomSource {
    /** {@code RandomSource.fork()} */
    RandomSource fork();

    /** {@code RandomSource.forkPositional()} */
    PositionalRandomFactory forkPositional();

    /** {@code RandomSource.nextInt()} */
    int nextInt();

    /** {@code RandomSource.nextInt(int bound)} */
    int nextInt(int bound);

    /** {@code RandomSource.nextLong()} */
    long nextLong();

    /** {@code RandomSource.nextDouble()} */
    double nextDouble();

    /** {@code RandomSource.consumeCount(int)} — default in vanilla too. */
    default void consumeCount(int count) {
        for (int i = 0; i < count; ++i) {
            this.nextInt();
        }
    }
}
