package moondream.gen.spline;

import moondream.gen.df.Evaluator;

/**
 * 样条控制点上的"值":要么是常数,要么是嵌套样条。
 *
 * <p>单独放一个顶层接口(而不是 {@code CubicSpline} 的内部接口)是必须的 ——
 * 让一个类实现自己内部的接口,在 javac 里会被判成 <em>cyclic inheritance</em>,
 * 而且会连带把别的文件报成一堆假错误。</p>
 */
public interface SplineValue {

    float apply(Evaluator eval, double x, double y, double z);
}
