package moondream.gen.df;

/**
 * 密度函数。和原版 {@code net.minecraft.world.level.levelgen.DensityFunction} 一一对应,
 * 只是把 {@code FunctionContext} 换成了 {@link Evaluator}(带每区块缓存)。
 *
 * <p>坐标是<b>方块坐标</b>(可以是小数)。返回值就是密度值,{@code > 0} 表示实心。</p>
 */
public interface DensityFunction {

    double compute(Evaluator eval, double x, double y, double z);
}
