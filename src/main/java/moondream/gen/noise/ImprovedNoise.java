package moondream.gen.noise;

/**
 * Port of {@code net.minecraft.world.level.levelgen.synth.ImprovedNoise} (23w13a_or_b).
 *
 * <p>Verbatim: the permutation-table shuffle (including the exact RNG call order
 * {@code nextDouble, nextDouble, nextDouble, 256x nextInt(256 - n)}), the gradient table
 * (copied from {@code SimplexNoise.GRADIENT}, which is the only part of {@code SimplexNoise} this
 * class uses — {@code SimplexNoise} itself is not ported), the {@code SHIFT_UP_EPSILON} y-quantising
 * in {@code noise(x,y,z,yScale,yMax)}, {@code sampleAndLerp}'s quirk of interpolating with the
 * <em>unshifted</em> y fraction while evaluating gradients at the shifted one, and the derivative
 * variant.</p>
 *
 * <p>The two arguments of {@code sampleAndLerp} that both look like "y" are load-bearing:
 * {@code d2 = yFrac - yOffset} is the gradient input, {@code d4 = yFrac} is the interpolation weight.</p>
 */
public final class ImprovedNoise {
    private static final float SHIFT_UP_EPSILON = 1.0E-7f;

    /** {@code SimplexNoise.GRADIENT}, verbatim (16 entries, duplicates included). */
    private static final int[][] GRADIENT = {
            {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0},
            {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
            {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1},
            {1, 1, 0}, {0, -1, 1}, {-1, 1, 0}, {0, -1, -1}
    };

    private final byte[] p;
    public final double xo;
    public final double yo;
    public final double zo;

    public ImprovedNoise(RandomSource randomSource) {
        int n;
        this.xo = randomSource.nextDouble() * 256.0;
        this.yo = randomSource.nextDouble() * 256.0;
        this.zo = randomSource.nextDouble() * 256.0;
        this.p = new byte[256];
        for (n = 0; n < 256; ++n) {
            this.p[n] = (byte) n;
        }
        for (n = 0; n < 256; ++n) {
            int n2 = randomSource.nextInt(256 - n);
            byte by = this.p[n];
            this.p[n] = this.p[n + n2];
            this.p[n + n2] = by;
        }
    }

    public double noise(double x, double y, double z) {
        return this.noise(x, y, z, 0.0, 0.0);
    }

    /**
     * {@code noise(double x, double y, double z, double yScale, double yMax)} — {@code yScale == 0}
     * disables the y-quantising (the {@code noise(x,y,z)} overload relies on that).
     */
    public double noise(double x, double y, double z, double yScale, double yMax) {
        double d6;
        double d7 = x + this.xo;
        double d8 = y + this.yo;
        double d9 = z + this.zo;
        int n = NoiseMath.floor(d7);
        int n2 = NoiseMath.floor(d8);
        int n3 = NoiseMath.floor(d9);
        double d10 = d7 - (double) n;
        double d11 = d8 - (double) n2;
        double d12 = d9 - (double) n3;
        if (yScale != 0.0) {
            double d13 = yMax >= 0.0 && yMax < d11 ? yMax : d11;
            d6 = (double) NoiseMath.floor(d13 / yScale + (double) 1.0E-7f) * yScale;
        } else {
            d6 = 0.0;
        }
        return this.sampleAndLerp(n, n2, n3, d10, d11 - d6, d12, d11);
    }

    public double noiseWithDerivative(double x, double y, double z, double[] derivativeOut) {
        double d4 = x + this.xo;
        double d5 = y + this.yo;
        double d6 = z + this.zo;
        int n = NoiseMath.floor(d4);
        int n2 = NoiseMath.floor(d5);
        int n3 = NoiseMath.floor(d6);
        double d7 = d4 - (double) n;
        double d8 = d5 - (double) n2;
        double d9 = d6 - (double) n3;
        return this.sampleWithDerivative(n, n2, n3, d7, d8, d9, derivativeOut);
    }

    private static double gradDot(int index, double x, double y, double z) {
        return dot(GRADIENT[index & 0xF], x, y, z);
    }

    private static double dot(int[] gradient, double x, double y, double z) {
        return (double) gradient[0] * x + (double) gradient[1] * y + (double) gradient[2] * z;
    }

    private int p(int index) {
        return this.p[index & 0xFF] & 0xFF;
    }

    private double sampleAndLerp(int n, int n2, int n3, double d, double d2, double d3, double d4) {
        int n4 = this.p(n);
        int n5 = this.p(n + 1);
        int n6 = this.p(n4 + n2);
        int n7 = this.p(n4 + n2 + 1);
        int n8 = this.p(n5 + n2);
        int n9 = this.p(n5 + n2 + 1);
        double d5 = gradDot(this.p(n6 + n3), d, d2, d3);
        double d6 = gradDot(this.p(n8 + n3), d - 1.0, d2, d3);
        double d7 = gradDot(this.p(n7 + n3), d, d2 - 1.0, d3);
        double d8 = gradDot(this.p(n9 + n3), d - 1.0, d2 - 1.0, d3);
        double d9 = gradDot(this.p(n6 + n3 + 1), d, d2, d3 - 1.0);
        double d10 = gradDot(this.p(n8 + n3 + 1), d - 1.0, d2, d3 - 1.0);
        double d11 = gradDot(this.p(n7 + n3 + 1), d, d2 - 1.0, d3 - 1.0);
        double d12 = gradDot(this.p(n9 + n3 + 1), d - 1.0, d2 - 1.0, d3 - 1.0);
        double d13 = NoiseMath.smoothstep(d);
        double d14 = NoiseMath.smoothstep(d4);
        double d15 = NoiseMath.smoothstep(d3);
        return NoiseMath.lerp3(d13, d14, d15, d5, d6, d7, d8, d9, d10, d11, d12);
    }

    private double sampleWithDerivative(int n, int n2, int n3, double d, double d2, double d3, double[] out) {
        int n4 = this.p(n);
        int n5 = this.p(n + 1);
        int n6 = this.p(n4 + n2);
        int n7 = this.p(n4 + n2 + 1);
        int n8 = this.p(n5 + n2);
        int n9 = this.p(n5 + n2 + 1);
        int n10 = this.p(n6 + n3);
        int n11 = this.p(n8 + n3);
        int n12 = this.p(n7 + n3);
        int n13 = this.p(n9 + n3);
        int n14 = this.p(n6 + n3 + 1);
        int n15 = this.p(n8 + n3 + 1);
        int n16 = this.p(n7 + n3 + 1);
        int n17 = this.p(n9 + n3 + 1);
        int[] nArray = GRADIENT[n10 & 0xF];
        int[] nArray2 = GRADIENT[n11 & 0xF];
        int[] nArray3 = GRADIENT[n12 & 0xF];
        int[] nArray4 = GRADIENT[n13 & 0xF];
        int[] nArray5 = GRADIENT[n14 & 0xF];
        int[] nArray6 = GRADIENT[n15 & 0xF];
        int[] nArray7 = GRADIENT[n16 & 0xF];
        int[] nArray8 = GRADIENT[n17 & 0xF];
        double d4 = dot(nArray, d, d2, d3);
        double d5 = dot(nArray2, d - 1.0, d2, d3);
        double d6 = dot(nArray3, d, d2 - 1.0, d3);
        double d7 = dot(nArray4, d - 1.0, d2 - 1.0, d3);
        double d8 = dot(nArray5, d, d2, d3 - 1.0);
        double d9 = dot(nArray6, d - 1.0, d2, d3 - 1.0);
        double d10 = dot(nArray7, d, d2 - 1.0, d3 - 1.0);
        double d11 = dot(nArray8, d - 1.0, d2 - 1.0, d3 - 1.0);
        double d12 = NoiseMath.smoothstep(d);
        double d13 = NoiseMath.smoothstep(d2);
        double d14 = NoiseMath.smoothstep(d3);
        double d15 = NoiseMath.lerp3(d12, d13, d14, nArray[0], nArray2[0], nArray3[0], nArray4[0], nArray5[0], nArray6[0], nArray7[0], nArray8[0]);
        double d16 = NoiseMath.lerp3(d12, d13, d14, nArray[1], nArray2[1], nArray3[1], nArray4[1], nArray5[1], nArray6[1], nArray7[1], nArray8[1]);
        double d17 = NoiseMath.lerp3(d12, d13, d14, nArray[2], nArray2[2], nArray3[2], nArray4[2], nArray5[2], nArray6[2], nArray7[2], nArray8[2]);
        double d18 = NoiseMath.lerp2(d13, d14, d5 - d4, d7 - d6, d9 - d8, d11 - d10);
        double d19 = NoiseMath.lerp2(d14, d12, d6 - d4, d10 - d8, d7 - d5, d11 - d9);
        double d20 = NoiseMath.lerp2(d12, d13, d8 - d4, d9 - d5, d10 - d6, d11 - d7);
        double d21 = NoiseMath.smoothstepDerivative(d);
        double d22 = NoiseMath.smoothstepDerivative(d2);
        double d23 = NoiseMath.smoothstepDerivative(d3);
        double d24 = d15 + d21 * d18;
        double d25 = d16 + d22 * d19;
        double d26 = d17 + d23 * d20;
        out[0] += d24;
        out[1] += d25;
        out[2] += d26;
        return NoiseMath.lerp3(d12, d13, d14, d4, d5, d6, d7, d8, d9, d10, d11);
    }
}
