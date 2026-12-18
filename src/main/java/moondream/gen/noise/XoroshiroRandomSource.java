package moondream.gen.noise;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Port of {@code net.minecraft.world.level.levelgen.XoroshiroRandomSource} (23w13a_or_b), including
 * the two nested pieces it needs: {@code Xoroshiro128PlusPlus} and the positional factory.
 *
 * <p>Fidelity notes:</p>
 * <ul>
 *   <li>{@code FLOAT_UNIT}/{@code nextFloat}/{@code nextBoolean}/{@code setSeed}/{@code nextGaussian}
 *       are dropped — nothing in the noise path uses them (see {@link RandomSource}).</li>
 *   <li>{@code DOUBLE_UNIT} is kept verbatim as the decompiled {@code (double) 1.110223E-16f}
 *       (a <em>float</em> literal widened to double, as in vanilla), NOT as the mathematically equal
 *       2^-53 double. That single-ulp-ish difference is part of vanilla's output; keeping it is
 *       deliberate.</li>
 *   <li>The MD5 hashing that Guava {@code Hashing.md5()/Charsets.UTF_8} performs is done with
 *       {@link MessageDigest} — same 16 bytes, pure JDK. {@code Longs.fromBytes} is reimplemented as
 *       big-endian assembly of 8 bytes, which is what Guava does.</li>
 *   <li>{@code RandomSupport.upgradeSeedTo128bit}/{@code mixStafford13} are inlined here rather than
 *       in a separate {@code RandomSupport} file (they are only used by this class).</li>
 * </ul>
 */
public final class XoroshiroRandomSource implements RandomSource {
    private static final double DOUBLE_UNIT = (double) 1.110223E-16f;

    private final Xoroshiro128PlusPlus randomNumberGenerator;

    public XoroshiroRandomSource(long seed) {
        this.randomNumberGenerator = new Xoroshiro128PlusPlus(upgradeSeedTo128bit(seed));
    }

    public XoroshiroRandomSource(long seedLo, long seedHi) {
        this.randomNumberGenerator = new Xoroshiro128PlusPlus(seedLo, seedHi);
    }

    @Override
    public RandomSource fork() {
        return new XoroshiroRandomSource(this.randomNumberGenerator.nextLong(), this.randomNumberGenerator.nextLong());
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        return new XoroshiroPositionalRandomFactory(this.randomNumberGenerator.nextLong(), this.randomNumberGenerator.nextLong());
    }

    @Override
    public int nextInt() {
        return (int) this.randomNumberGenerator.nextLong();
    }

    @Override
    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("Bound must be positive");
        }
        long l = Integer.toUnsignedLong(this.nextInt());
        long l2 = l * (long) bound;
        long l3 = l2 & 0xFFFFFFFFL;
        if (l3 < (long) bound) {
            int n2 = Integer.remainderUnsigned(~bound + 1, bound);
            while (l3 < (long) n2) {
                l = Integer.toUnsignedLong(this.nextInt());
                l2 = l * (long) bound;
                l3 = l2 & 0xFFFFFFFFL;
            }
        }
        return (int) (l2 >> 32);
    }

    @Override
    public long nextLong() {
        return this.randomNumberGenerator.nextLong();
    }

    @Override
    public double nextDouble() {
        return (double) this.nextBits(53) * DOUBLE_UNIT;
    }

    @Override
    public void consumeCount(int count) {
        for (int i = 0; i < count; ++i) {
            this.randomNumberGenerator.nextLong();
        }
    }

    private long nextBits(int bits) {
        return this.randomNumberGenerator.nextLong() >>> 64 - bits;
    }

    /** RandomSupport.mixStafford13(long) */
    static long mixStafford13(long l) {
        l = (l ^ l >>> 30) * -4658895280553007687L;
        l = (l ^ l >>> 27) * -7723592293110705685L;
        return l ^ l >>> 31;
    }

    /** RandomSupport.upgradeSeedTo128bit(long) */
    static Seed128bit upgradeSeedTo128bit(long seed) {
        long l2 = seed ^ 0x6A09E667F3BCC909L;
        long l3 = l2 + -7046029254386353131L;
        return new Seed128bit(mixStafford13(l2), mixStafford13(l3));
    }

    /** RandomSupport.Seed128bit */
    record Seed128bit(long seedLo, long seedHi) {
    }

    /** Port of {@code net.minecraft.world.level.levelgen.Xoroshiro128PlusPlus}. */
    public static final class Xoroshiro128PlusPlus {
        private long seedLo;
        private long seedHi;

        public Xoroshiro128PlusPlus(Seed128bit seed) {
            this(seed.seedLo(), seed.seedHi());
        }

        public Xoroshiro128PlusPlus(long seedLo, long seedHi) {
            this.seedLo = seedLo;
            this.seedHi = seedHi;
            if ((this.seedLo | this.seedHi) == 0L) {
                this.seedLo = -7046029254386353131L;
                this.seedHi = 7640891576956012809L;
            }
        }

        public long nextLong() {
            long l = this.seedLo;
            long l2 = this.seedHi;
            long l3 = Long.rotateLeft(l + l2, 17) + l;
            this.seedLo = Long.rotateLeft(l, 49) ^ (l2 ^= l) ^ l2 << 21;
            this.seedHi = Long.rotateLeft(l2, 28);
            return l3;
        }
    }

    /**
     * Port of {@code XoroshiroRandomSource.XoroshiroPositionalRandomFactory}. Vanilla calls the
     * seed-taking method {@code forkPositional()} on the owning source; older mappings (and the task
     * brief) call it {@code createPositionalRandomFactory} — same thing, same two consumed longs.
     */
    public static final class XoroshiroPositionalRandomFactory implements PositionalRandomFactory {
        private final long seedLo;
        private final long seedHi;

        public XoroshiroPositionalRandomFactory(long seedLo, long seedHi) {
            this.seedLo = seedLo;
            this.seedHi = seedHi;
        }

        @Override
        public RandomSource at(int x, int y, int z) {
            long l = NoiseMath.getSeed(x, y, z);
            long l2 = l ^ this.seedLo;
            return new XoroshiroRandomSource(l2, this.seedHi);
        }

        @Override
        public RandomSource fromHashOf(String name) {
            byte[] digest = md5(name);
            long l = fromBytes(digest, 0);
            long l2 = fromBytes(digest, 8);
            return new XoroshiroRandomSource(l ^ this.seedLo, l2 ^ this.seedHi);
        }

        private static byte[] md5(String name) {
            try {
                return MessageDigest.getInstance("MD5").digest(name.getBytes(StandardCharsets.UTF_8));
            } catch (NoSuchAlgorithmException e) {
                // MD5 is required of every JDK; this cannot happen on a compliant runtime.
                throw new IllegalStateException("MD5 not available", e);
            }
        }

        /** Guava {@code Longs.fromBytes(b0..b7)}: big-endian, two's complement. */
        private static long fromBytes(byte[] bytes, int offset) {
            long result = 0L;
            for (int i = 0; i < 8; ++i) {
                result = result << 8 | (long) (bytes[offset + i] & 0xFF);
            }
            return result;
        }
    }
}
