package moondream.gen.spline;

import moondream.gen.df.DensityFunction;
import moondream.gen.df.Evaluator;

/**
 * 三次样条,逐行对应原版 {@code net.minecraft.util.CubicSpline}。
 *
 * <p>原版这段数学只出现在 {@code TerrainProvider}(offset / factor / jaggedness 的样条)里,
 * 而它决定了地形高度,所以必须一模一样:</p>
 * <ul>
 *   <li>区间内:cubic Hermite,
 *       {@code lerp(t, v0, v1) + t*(1-t) * lerp(t, d0*(x1-x0)-(v1-v0), -d1*(x1-x0)+(v1-v0))}</li>
 *   <li>区间外:按端点导数线性外推</li>
 *   <li>{@code addPoint(x, value)} 的导数默认 0(所以是平滑过渡,不是折线)</li>
 * </ul>
 *
 * <p>数值全部用 {@code float},和原版一致 —— 用 double 会让样条端点差最后几位。</p>
 */
public final class CubicSpline implements SplineValue {

    private final DensityFunction coordinate;
    private final float[] locations;
    private final SplineValue[] values;
    private final float[] derivatives;

    private CubicSpline(DensityFunction coordinate, float[] locations, SplineValue[] values, float[] derivatives) {
        this.coordinate = coordinate;
        this.locations = locations;
        this.values = values;
        this.derivatives = derivatives;
    }

    public static Builder builder(DensityFunction coordinate) {
        return new Builder(coordinate);
    }

    @Override
    public float apply(Evaluator eval, double x, double y, double z) {
        float f = (float) this.coordinate.compute(eval, x, y, z);
        int start = findIntervalStart(this.locations, f);
        int last = this.locations.length - 1;
        if (start < 0) {
            return linearExtend(f, this.locations, this.values[0].apply(eval, x, y, z), this.derivatives, 0);
        }
        if (start == last) {
            return linearExtend(f, this.locations, this.values[last].apply(eval, x, y, z), this.derivatives, last);
        }
        float x0 = this.locations[start];
        float x1 = this.locations[start + 1];
        float t = (f - x0) / (x1 - x0);
        float v0 = this.values[start].apply(eval, x, y, z);
        float v1 = this.values[start + 1].apply(eval, x, y, z);
        float d0 = this.derivatives[start];
        float d1 = this.derivatives[start + 1];
        float a = d0 * (x1 - x0) - (v1 - v0);
        float b = -d1 * (x1 - x0) + (v1 - v0);
        return lerp(t, v0, v1) + t * (1.0f - t) * lerp(t, a, b);
    }

    private static float lerp(float delta, float start, float end) {
        return start + delta * (end - start);
    }

    private static float linearExtend(float f, float[] locations, float value, float[] derivatives, int index) {
        float derivative = derivatives[index];
        if (derivative == 0.0f) {
            return value;
        }
        return value + derivative * (f - locations[index]);
    }

    /** 原版 {@code Mth.binarySearch(0, len, n -> f < locations[n]) - 1} */
    private static int findIntervalStart(float[] locations, float f) {
        int start = 0;
        int length = locations.length;
        while (length > 0) {
            int half = length / 2;
            int mid = start + half;
            if (f < locations[mid]) {
                length = half;
                continue;
            }
            start = mid + 1;
            length -= half + 1;
        }
        return start - 1;
    }

    /** 常数控制点。 */
    public static final class Constant implements SplineValue {
        private final float value;

        public Constant(float value) {
            this.value = value;
        }

        @Override
        public float apply(Evaluator eval, double x, double y, double z) {
            return this.value;
        }
    }

    /** 原版 {@code CubicSpline.Builder}:必须按 x 升序 addPoint。 */
    public static final class Builder {
        private final DensityFunction coordinate;
        private float[] locations = new float[8];
        private SplineValue[] values = new SplineValue[8];
        private float[] derivatives = new float[8];
        private int size;

        private Builder(DensityFunction coordinate) {
            this.coordinate = coordinate;
        }

        public Builder addPoint(float location, float value) {
            return addPoint(location, new Constant(value), 0.0f);
        }

        public Builder addPoint(float location, float value, float derivative) {
            return addPoint(location, new Constant(value), derivative);
        }

        public Builder addPoint(float location, CubicSpline spline) {
            return addPoint(location, spline, 0.0f);
        }

        /** 控制点的值既可能是常数也可能是嵌套样条。 */
        public Builder addPoint(float location, SplineValue value) {
            return addPoint(location, value, 0.0f);
        }

        private Builder addPoint(float location, SplineValue value, float derivative) {
            if (this.size > 0 && location <= this.locations[this.size - 1]) {
                throw new IllegalArgumentException("控制点必须按升序添加: " + location);
            }
            if (this.size == this.locations.length) {
                int newSize = this.size * 2;
                this.locations = java.util.Arrays.copyOf(this.locations, newSize);
                this.values = java.util.Arrays.copyOf(this.values, newSize);
                this.derivatives = java.util.Arrays.copyOf(this.derivatives, newSize);
            }
            this.locations[this.size] = location;
            this.values[this.size] = value;
            this.derivatives[this.size] = derivative;
            this.size++;
            return this;
        }

        public CubicSpline build() {
            if (this.size == 0) {
                throw new IllegalStateException("样条一个控制点都没有");
            }
            float[] locs = java.util.Arrays.copyOf(this.locations, this.size);
            SplineValue[] vals = java.util.Arrays.copyOf(this.values, this.size);
            float[] ders = java.util.Arrays.copyOf(this.derivatives, this.size);
            return new CubicSpline(this.coordinate, locs, vals, ders);
        }
    }
}
