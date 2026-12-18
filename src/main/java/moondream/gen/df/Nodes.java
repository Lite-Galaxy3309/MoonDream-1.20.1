package moondream.gen.df;

import moondream.gen.noise.NormalNoise;
import moondream.gen.spline.CubicSpline;

/**
 * 所有密度函数节点。
 *
 * <p>每个类的 {@code compute} 都是从 23w13a_or_b 的反编译源码逐行抄的,注释里标了出处。
 * 特别容易搞错的几处:</p>
 * <ul>
 *   <li>{@code squeeze} / {@code quarter_negative} / {@code half_negative} 的符号判断
 *       ({@code d > 0} 时原样返回,不是取绝对值)</li>
 *   <li>{@code min}/{@code max} 原版带短路,但结果和逐个求值一样</li>
 *   <li>{@code blend_density} 在没有旧区块混合数据时是<b>恒等</b>
 *       ({@code Blender.empty().blendDensity()} 直接返回原值)</li>
 *   <li>{@code interpolated} 不是"平滑",而是 4x8x4 格点 + 三线性插值(见 {@link Interpolated})</li>
 * </ul>
 */
public final class Nodes {

    private Nodes() {
    }

    /* ------------------------------------------------------------------ 基础 */

    public static DensityFunction constant(final double value) {
        return new DensityFunction() {
            @Override
            public double compute(Evaluator eval, double x, double y, double z) {
                return value;
            }

            @Override
            public String toString() {
                return "constant(" + value + ")";
            }
        };
    }

    public static DensityFunction zero() {
        return constant(0.0D);
    }

    /** {@code DensityFunctions.TwoArgumentSimpleFunction.Type} */
    public enum TwoArg {
        ADD, MUL, MIN, MAX
    }

    public static DensityFunction add(DensityFunction a, DensityFunction b) {
        return new Ap2(TwoArg.ADD, a, b);
    }

    public static DensityFunction mul(DensityFunction a, DensityFunction b) {
        return new Ap2(TwoArg.MUL, a, b);
    }

    public static DensityFunction min(DensityFunction a, DensityFunction b) {
        return new Ap2(TwoArg.MIN, a, b);
    }

    public static DensityFunction max(DensityFunction a, DensityFunction b) {
        return new Ap2(TwoArg.MAX, a, b);
    }

    /** {@code DensityFunctions.Mapped.Type} */
    public enum Mapped {
        ABS, SQUARE, CUBE, HALF_NEGATIVE, QUARTER_NEGATIVE, SQUEEZE
    }

    public static DensityFunction mapped(Mapped type, DensityFunction input) {
        return new MappedNode(type, input);
    }

    public static DensityFunction clamp(DensityFunction input, double min, double max) {
        return new Clamp(input, min, max);
    }

    public static DensityFunction yClampedGradient(int fromY, int toY, double fromValue, double toValue) {
        return new YClampedGradient(fromY, toY, fromValue, toValue);
    }

    /* ------------------------------------------------------------------ 噪声 */

    public static DensityFunction noise(NormalNoise noise, double xzScale, double yScale) {
        return new NoiseNode(noise, xzScale, yScale);
    }

    public static DensityFunction shiftedNoise(DensityFunction shiftX, DensityFunction shiftY,
                                               DensityFunction shiftZ, double xzScale, double yScale,
                                               NormalNoise noise) {
        return new ShiftedNoiseNode(shiftX, shiftY, shiftZ, xzScale, yScale, noise);
    }

    public static DensityFunction shiftA(NormalNoise noise) {
        return new ShiftNode(ShiftNode.Kind.A, noise);
    }

    public static DensityFunction shiftB(NormalNoise noise) {
        return new ShiftNode(ShiftNode.Kind.B, noise);
    }

    public static DensityFunction shift(NormalNoise noise) {
        return new ShiftNode(ShiftNode.Kind.PLAIN, noise);
    }

    public static DensityFunction weirdScaledSampler(DensityFunction input, NormalNoise noise, boolean type2) {
        return new WeirdScaledSampler(input, noise, type2);
    }

    /* ---------------------------------------------------------------- 缓存/标记 */

    public static DensityFunction flatCache(DensityFunction child) {
        return new FlatCache(child);
    }

    public static DensityFunction cache2d(DensityFunction child) {
        return new Cache2D(child);
    }

    /** 原版 {@code cache_once}:同一个插值步内只算一次。我们的求值顺序天然不重复,直接透传。 */
    public static DensityFunction cacheOnce(DensityFunction child) {
        return child;
    }

    public static DensityFunction interpolated(DensityFunction child) {
        return new Interpolated(child);
    }

    /** 没有旧区块混合数据时 {@code BlendDensity} 就是恒等映射。 */
    public static DensityFunction blendDensity(DensityFunction child) {
        return child;
    }

    /* --------------------------------------------------------------- 选择/其它 */

    public static DensityFunction rangeChoice(DensityFunction input, double minInclusive,
                                              double maxExclusive, DensityFunction inRange,
                                              DensityFunction outOfRange) {
        return new RangeChoice(input, minInclusive, maxExclusive, inRange, outOfRange);
    }

    public static DensityFunction spline(CubicSpline spline) {
        return new SplineNode(spline);
    }

    /**
     * 1.21.2 才有的 {@code minecraft:find_top_surface}。
     *
     * <p>语义按 {@code NoiseChunk.computePreliminarySurfaceLevel} 反推(见注释),
     * 用 {@code > 0} 判断实心 —— JSON 里给密度函数加了 {@code -0.390625},
     * 正好抵掉原版的 {@code > 0.390625},两者等价。</p>
     */
    public static DensityFunction findTopSurface(int cellHeight, DensityFunction density,
                                                 int lowerBound, DensityFunction upperBound) {
        return new FindTopSurface(cellHeight, density, lowerBound, upperBound);
    }

    /**
     * 1.21.2 才有的 {@code minecraft:invert}。1.19.4 的反编译源码里没有这个节点,
     * 语义只能反推。见 {@link InvertMode} 的说明。
     */
    public static DensityFunction invert(DensityFunction child, InvertMode mode) {
        return new InvertNode(child, mode);
    }

    /* ================================================================== 实现 */

    /** {@code Ap2.compute} */
    static final class Ap2 implements DensityFunction {
        private final TwoArg type;
        private final DensityFunction a;
        private final DensityFunction b;

        Ap2(TwoArg type, DensityFunction a, DensityFunction b) {
            this.type = type;
            this.a = a;
            this.b = b;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            double d = this.a.compute(eval, x, y, z);
            switch (this.type) {
                case ADD:
                    return d + this.b.compute(eval, x, y, z);
                case MUL:
                    if (d == 0.0D) {
                        return 0.0D;
                    }
                    return d * this.b.compute(eval, x, y, z);
                case MIN:
                    return Math.min(d, this.b.compute(eval, x, y, z));
                case MAX:
                    return Math.max(d, this.b.compute(eval, x, y, z));
                default:
                    throw new IllegalStateException(this.type.name());
            }
        }

        @Override
        public String toString() {
            return this.type.name().toLowerCase(java.util.Locale.ROOT) + "(" + this.a + ", " + this.b + ")";
        }
    }

    /** {@code DensityFunctions.Mapped.transform} */
    static final class MappedNode implements DensityFunction {
        private final Mapped type;
        private final DensityFunction input;

        MappedNode(Mapped type, DensityFunction input) {
            this.type = type;
            this.input = input;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            return transform(this.type, this.input.compute(eval, x, y, z));
        }

        static double transform(Mapped type, double d) {
            switch (type) {
                case ABS:
                    return Math.abs(d);
                case SQUARE:
                    return d * d;
                case CUBE:
                    return d * d * d;
                case HALF_NEGATIVE:
                    return d > 0.0D ? d : d * 0.5D;
                case QUARTER_NEGATIVE:
                    return d > 0.0D ? d : d * 0.25D;
                case SQUEEZE: {
                    double clamped = clampDouble(d, -1.0D, 1.0D);
                    return clamped / 2.0D - clamped * clamped * clamped / 24.0D;
                }
                default:
                    throw new IllegalStateException(type.name());
            }
        }

        @Override
        public String toString() {
            return this.type.name().toLowerCase(java.util.Locale.ROOT) + "(" + this.input + ")";
        }
    }

    /** {@code DensityFunctions.Clamp} → {@code Mth.clamp} */
    static final class Clamp implements DensityFunction {
        private final DensityFunction input;
        private final double min;
        private final double max;

        Clamp(DensityFunction input, double min, double max) {
            this.input = input;
            this.min = min;
            this.max = max;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            return clampDouble(this.input.compute(eval, x, y, z), this.min, this.max);
        }

        @Override
        public String toString() {
            return "clamp(" + this.input + ", " + this.min + ", " + this.max + ")";
        }
    }

    /** {@code DensityFunctions.YClampedGradient} → {@code Mth.clampedMap} */
    static final class YClampedGradient implements DensityFunction {
        private final int fromY;
        private final int toY;
        private final double fromValue;
        private final double toValue;

        YClampedGradient(int fromY, int toY, double fromValue, double toValue) {
            this.fromY = fromY;
            this.toY = toY;
            this.fromValue = fromValue;
            this.toValue = toValue;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            // Mth.clampedMap(y, fromY, toY, fromValue, toValue)
            return clampedLerp((y - this.fromY) / (this.toY - this.fromY), this.fromValue, this.toValue);
        }

        @Override
        public String toString() {
            return "y_clamped_gradient(" + this.fromY + "→" + this.toY + ")";
        }
    }

    /** {@code DensityFunctions.Noise} */
    static final class NoiseNode implements DensityFunction {
        private final NormalNoise noise;
        private final double xzScale;
        private final double yScale;

        NoiseNode(NormalNoise noise, double xzScale, double yScale) {
            this.noise = noise;
            this.xzScale = xzScale;
            this.yScale = yScale;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            return this.noise.getValue(x * this.xzScale, y * this.yScale, z * this.xzScale);
        }

        @Override
        public String toString() {
            return "noise(" + this.noise + ", " + this.xzScale + ", " + this.yScale + ")";
        }
    }

    /** {@code DensityFunctions.ShiftedNoise} */
    static final class ShiftedNoiseNode implements DensityFunction {
        private final DensityFunction shiftX;
        private final DensityFunction shiftY;
        private final DensityFunction shiftZ;
        private final double xzScale;
        private final double yScale;
        private final NormalNoise noise;

        ShiftedNoiseNode(DensityFunction shiftX, DensityFunction shiftY, DensityFunction shiftZ,
                         double xzScale, double yScale, NormalNoise noise) {
            this.shiftX = shiftX;
            this.shiftY = shiftY;
            this.shiftZ = shiftZ;
            this.xzScale = xzScale;
            this.yScale = yScale;
            this.noise = noise;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            double dx = x * this.xzScale + this.shiftX.compute(eval, x, y, z);
            double dy = y * this.yScale + this.shiftY.compute(eval, x, y, z);
            double dz = z * this.xzScale + this.shiftZ.compute(eval, x, y, z);
            return this.noise.getValue(dx, dy, dz);
        }

        @Override
        public String toString() {
            return "shifted_noise(" + this.noise + ")";
        }
    }

    /** {@code DensityFunctions.ShiftA / ShiftB / Shift}(都是 {@code ShiftNoise}) */
    static final class ShiftNode implements DensityFunction {
        enum Kind {
            A, B, PLAIN
        }

        private final Kind kind;
        private final NormalNoise noise;

        ShiftNode(Kind kind, NormalNoise noise) {
            this.kind = kind;
            this.noise = noise;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            switch (this.kind) {
                case A:
                    return sample(x, 0.0D, z);
                case B:
                    return sample(z, x, 0.0D);
                case PLAIN:
                    return sample(x, y, z);
                default:
                    throw new IllegalStateException(this.kind.name());
            }
        }

        private double sample(double a, double b, double c) {
            return this.noise.getValue(a * 0.25D, b * 0.25D, c * 0.25D) * 4.0D;
        }

        @Override
        public String toString() {
            return "shift_" + this.kind.name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** {@code DensityFunctions.WeirdScaledSampler} + {@code RarityValueMapper} */
    static final class WeirdScaledSampler implements DensityFunction {
        private final DensityFunction input;
        private final NormalNoise noise;
        /** false = TYPE1(3D 表),true = TYPE2(2D 表) */
        private final boolean type2;

        WeirdScaledSampler(DensityFunction input, NormalNoise noise, boolean type2) {
            this.input = input;
            this.noise = noise;
            this.type2 = type2;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            double rarity = rarity(this.type2, this.input.compute(eval, x, y, z));
            return rarity * Math.abs(this.noise.getValue(x / rarity, y / rarity, z / rarity));
        }

        /** {@code NoiseRouterData.QuantizedSpaghettiRarity} */
        static double rarity(boolean type2, double d) {
            if (type2) {
                if (d < -0.75D) {
                    return 0.5D;
                }
                if (d < -0.5D) {
                    return 0.75D;
                }
                if (d < 0.5D) {
                    return 1.0D;
                }
                if (d < 0.75D) {
                    return 2.0D;
                }
                return 3.0D;
            }
            if (d < -0.5D) {
                return 0.75D;
            }
            if (d < 0.0D) {
                return 1.0D;
            }
            if (d < 0.5D) {
                return 1.5D;
            }
            return 2.0D;
        }

        @Override
        public String toString() {
            return "weird_scaled_sampler(" + this.input + ")";
        }
    }

    /**
     * {@code NoiseChunk.FlatCache}:在每个 quart 列(4 格)上、y=0 处求一次值,整列共用。
     * 这正是 {@code shift_x}/{@code shift_z}/{@code continents}/{@code erosion}/{@code ridges} 便宜的原因。
     */
    static final class FlatCache implements DensityFunction {
        private final DensityFunction child;

        FlatCache(DensityFunction child) {
            this.child = child;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            double[] values = (double[]) eval.scratch(this);
            if (values == null) {
                int quartMinX = eval.chunkMinX >> 2;
                int quartMinZ = eval.chunkMinZ >> 2;
                int size = (16 / Evaluator.CELL_WIDTH) + 1;
                values = new double[size * size];
                for (int ix = 0; ix < size; ix++) {
                    for (int iz = 0; iz < size; iz++) {
                        values[ix * size + iz] = this.child.compute(eval,
                                (quartMinX + ix) << 2, 0.0D, (quartMinZ + iz) << 2);
                    }
                }
                eval.scratch(this, values);
            }
            int quartMinX = eval.chunkMinX >> 2;
            int quartMinZ = eval.chunkMinZ >> 2;
            int size = (16 / Evaluator.CELL_WIDTH) + 1;
            int ix = ((int) Math.floor(x) >> 2) - quartMinX;
            int iz = ((int) Math.floor(z) >> 2) - quartMinZ;
            if (ix >= 0 && iz >= 0 && ix < size && iz < size) {
                return values[ix * size + iz];
            }
            return this.child.compute(eval, x, y, z);
        }

        @Override
        public String toString() {
            return "flat_cache(" + this.child + ")";
        }
    }

    /** {@code NoiseChunk.Cache2D}:同一个 (x,z) 列只算一次。 */
    static final class Cache2D implements DensityFunction {
        private final DensityFunction child;

        Cache2D(DensityFunction child) {
            this.child = child;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            double[] last = (double[]) eval.scratch(this);
            if (last == null) {
                last = new double[]{Double.NaN, 0.0D, 0.0D};
                eval.scratch(this, last);
            }
            if (last[0] == x && last[1] == z) {
                return last[2];
            }
            double value = this.child.compute(eval, x, y, z);
            last[0] = x;
            last[1] = z;
            last[2] = value;
            return value;
        }

        @Override
        public String toString() {
            return "cache_2d(" + this.child + ")";
        }
    }

    /**
     * {@code NoiseChunk.NoiseInterpolator}:4x8x4 的格点值 + 三线性插值。
     *
     * <p>格点坐标:<br>
     * x = 区块最小 x + 4*i (i=0..4)<br>
     * z = 区块最小 z + 4*j (j=0..4)<br>
     * y = minY + 8*k (k=0..cellCountY)<br>
     * 插值顺序照 {@code Mth.lerp3}:先 x 再 y,最后 z。</p>
     */
    static final class Interpolated implements DensityFunction {
        private final DensityFunction child;

        Interpolated(DensityFunction child) {
            this.child = child;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            // 单点直采:不建插值网格,直接求值。只用于"定位用"的高度估计(环形山坑心),
            // 不做地形方块,所以没有插值带来的那一两格误差也无所谓。
            if (eval.directSampling) {
                return this.child.compute(eval, x, y, z);
            }
            double[] grid = (double[]) eval.scratch(this);
            int nxz = eval.cellCountXZ + 1;
            int ny = eval.cellCountY + 1;
            if (grid == null || grid.length != nxz * nxz * ny) {
                grid = new double[nxz * nxz * ny];
                for (int ix = 0; ix < nxz; ix++) {
                    for (int iz = 0; iz < nxz; iz++) {
                        for (int iy = 0; iy < ny; iy++) {
                            grid[index(ix, iz, iy, nxz, ny)] = this.child.compute(eval,
                                    eval.chunkMinX + ix * Evaluator.CELL_WIDTH,
                                    eval.minY + iy * Evaluator.CELL_HEIGHT,
                                    eval.chunkMinZ + iz * Evaluator.CELL_WIDTH);
                        }
                    }
                }
                eval.scratch(this, grid);
            }

            double fx = (x - eval.chunkMinX) / Evaluator.CELL_WIDTH;
            double fy = (y - eval.minY) / Evaluator.CELL_HEIGHT;
            double fz = (z - eval.chunkMinZ) / Evaluator.CELL_WIDTH;

            int ix = clampIndex((int) Math.floor(fx), eval.cellCountXZ);
            int iy = clampIndex((int) Math.floor(fy), eval.cellCountY);
            int iz = clampIndex((int) Math.floor(fz), eval.cellCountXZ);
            double tx = fx - ix;
            double ty = fy - iy;
            double tz = fz - iz;

            double v000 = grid[index(ix, iz, iy, nxz, ny)];
            double v100 = grid[index(ix + 1, iz, iy, nxz, ny)];
            double v010 = grid[index(ix, iz, iy + 1, nxz, ny)];
            double v110 = grid[index(ix + 1, iz, iy + 1, nxz, ny)];
            double v001 = grid[index(ix, iz + 1, iy, nxz, ny)];
            double v101 = grid[index(ix + 1, iz + 1, iy, nxz, ny)];
            double v011 = grid[index(ix, iz + 1, iy + 1, nxz, ny)];
            double v111 = grid[index(ix + 1, iz + 1, iy + 1, nxz, ny)];

            double xz00 = lerp(ty, lerp(tx, v000, v100), lerp(tx, v010, v110));
            double xz01 = lerp(ty, lerp(tx, v001, v101), lerp(tx, v011, v111));
            return lerp(tz, xz00, xz01);
        }

        private static int index(int ix, int iz, int iy, int nxz, int ny) {
            return (ix * nxz + iz) * ny + iy;
        }

        private static int clampIndex(int value, int max) {
            if (value < 0) {
                return 0;
            }
            return Math.min(value, max - 1);
        }

        @Override
        public String toString() {
            return "interpolated(" + this.child + ")";
        }
    }

    /** {@code DensityFunctions.RangeChoice} */
    static final class RangeChoice implements DensityFunction {
        private final DensityFunction input;
        private final double minInclusive;
        private final double maxExclusive;
        private final DensityFunction inRange;
        private final DensityFunction outOfRange;

        RangeChoice(DensityFunction input, double minInclusive, double maxExclusive,
                    DensityFunction inRange, DensityFunction outOfRange) {
            this.input = input;
            this.minInclusive = minInclusive;
            this.maxExclusive = maxExclusive;
            this.inRange = inRange;
            this.outOfRange = outOfRange;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            double d = this.input.compute(eval, x, y, z);
            if (d >= this.minInclusive && d < this.maxExclusive) {
                return this.inRange.compute(eval, x, y, z);
            }
            return this.outOfRange.compute(eval, x, y, z);
        }

        @Override
        public String toString() {
            return "range_choice(" + this.input + ")";
        }
    }

    /** {@code DensityFunctions.Spline} */
    static final class SplineNode implements DensityFunction {
        private final CubicSpline spline;

        SplineNode(CubicSpline spline) {
            this.spline = spline;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            return this.spline.apply(eval, x, y, z);
        }

        @Override
        public String toString() {
            return "spline";
        }
    }

    /**
     * {@code find_top_surface}。
     *
     * <p>原版 1.19.4 没有这个节点,但有等价逻辑({@code NoiseChunk.computePreliminarySurfaceLevel}):</p>
     * <pre>
     * int y = minY + height;
     * for (y = minY + height; y &gt;= minY; y -= cellHeight)
     *     if (initialDensityNoJaggedness.compute(x, y, z) &gt; 0.390625) return y;
     * return Integer.MAX_VALUE;
     * </pre>
     * <p>1.21.2 把这个扫描提到了 JSON 里:区间由 {@code lower_bound}/{@code upper_bound} 给,
     * 阈值由调用方在 {@code density} 里减掉。所以这里判断 {@code > 0}。</p>
     */
    static final class FindTopSurface implements DensityFunction {
        private final int cellHeight;
        private final DensityFunction density;
        private final int lowerBound;
        private final DensityFunction upperBound;

        FindTopSurface(int cellHeight, DensityFunction density, int lowerBound, DensityFunction upperBound) {
            this.cellHeight = Math.max(1, cellHeight);
            this.density = density;
            this.lowerBound = lowerBound;
            this.upperBound = upperBound;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            int qx = ((int) Math.floor(x)) >> 2 << 2;
            int qz = ((int) Math.floor(z)) >> 2 << 2;
            double[] last = (double[]) eval.scratch(this);
            if (last == null) {
                last = new double[]{Double.NaN, 0.0D, Double.NaN};
                eval.scratch(this, last);
            }
            if (last[0] == qx && last[1] == qz) {
                return last[2];
            }
            int start = (int) Math.floor(clampDouble(
                    this.upperBound.compute(eval, qx, 0.0D, qz), this.lowerBound, eval.maxY - 1));
            double result = Integer.MAX_VALUE;
            for (int yy = start; yy >= this.lowerBound; yy -= this.cellHeight) {
                if (this.density.compute(eval, qx, yy, qz) > 0.0D) {
                    result = yy;
                    break;
                }
            }
            last[0] = qx;
            last[1] = qz;
            last[2] = result;
            return result;
        }

        @Override
        public String toString() {
            return "find_top_surface";
        }
    }

    /** {@code minecraft:invert} 的实现,候选语义见 {@link InvertMode}。 */
    static final class InvertNode implements DensityFunction {
        private final DensityFunction child;
        private final InvertMode mode;

        InvertNode(DensityFunction child, InvertMode mode) {
            this.child = child;
            this.mode = mode;
        }

        @Override
        public double compute(Evaluator eval, double x, double y, double z) {
            double d = this.child.compute(eval, x, y, z);
            switch (this.mode) {
                case ONE_MINUS:
                    return 1.0D - d;
                case RECIPROCAL:
                    return d == 0.0D ? 0.0D : 1.0D / d;
                case NEG:
                default:
                    return -d;
            }
        }

        @Override
        public String toString() {
            return "invert[" + this.mode.name().toLowerCase(java.util.Locale.ROOT) + "](" + this.child + ")";
        }
    }

    /* ------------------------------------------------------------------ 数学 */

    static double clampDouble(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    static double clampedLerp(double delta, double start, double end) {
        if (delta < 0.0D) {
            return start;
        }
        if (delta > 1.0D) {
            return end;
        }
        return lerp(delta, start, end);
    }

    static double lerp(double delta, double start, double end) {
        return start + delta * (end - start);
    }
}
