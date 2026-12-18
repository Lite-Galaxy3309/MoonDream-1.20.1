package moondream.gen.noise;

/**
 * Verbatim copies of the {@code net.minecraft.util.Mth} helpers that the noise port touches.
 *
 * <p>Package-private on purpose: this is not part of the public noise API. Every body below is a
 * literal transcription of the decompiled 23w13a_or_b {@code Mth} (line numbers noted per method);
 * do not "tidy" the arithmetic order, it is load-bearing for bit-exact reproduction.</p>
 */
final class NoiseMath {
    private NoiseMath() {
    }

    /** Mth.floor(double) */
    static int floor(double d) {
        int i = (int) d;
        return d < (double) i ? i - 1 : i;
    }

    /** Mth.lfloor(double) */
    static long lfloor(double d) {
        long l = (long) d;
        return d < (double) l ? l - 1L : l;
    }

    /** Mth.lerp(double delta, double start, double end) */
    static double lerp(double delta, double start, double end) {
        return start + delta * (end - start);
    }

    /** Mth.lerp2(...) */
    static double lerp2(double d, double d2, double d3, double d4, double d5, double d6) {
        return lerp(d2, lerp(d, d3, d4), lerp(d, d5, d6));
    }

    /** Mth.lerp3(...) */
    static double lerp3(double d, double d2, double d3, double d4, double d5, double d6, double d7,
                        double d8, double d9, double d10, double d11) {
        return lerp(d3, lerp2(d, d2, d4, d5, d6, d7), lerp2(d, d2, d8, d9, d10, d11));
    }

    /** Mth.clampedLerp(double value, double limit, double delta) */
    static double clampedLerp(double d, double d2, double d3) {
        if (d3 < 0.0) {
            return d;
        }
        if (d3 > 1.0) {
            return d2;
        }
        return lerp(d3, d, d2);
    }

    /** Mth.smoothstep(double) */
    static double smoothstep(double d) {
        return d * d * d * (d * (d * 6.0 - 15.0) + 10.0);
    }

    /** Mth.smoothstepDerivative(double) */
    static double smoothstepDerivative(double d) {
        return 30.0 * d * d * (d - 1.0) * (d - 1.0);
    }

    /** Mth.getSeed(int x, int y, int z) */
    static long getSeed(int n, int n2, int n3) {
        long l = (long) (n * 3129871) ^ (long) n3 * 116129781L ^ (long) n2;
        l = l * l * 42317861L + l * 11L;
        return l >> 16;
    }
}
