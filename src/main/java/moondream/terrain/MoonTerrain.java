package moondream.terrain;

/**
 * 地形来源。实现有两个:
 * <ul>
 *   <li>{@link NoiseTerrain} —— 解释 the_moon 的 density_function JSON(真正的地形)</li>
 *   <li>{@link FallbackTerrain} —— 引擎初始化/求值失败时的兜底末地石地形</li>
 * </ul>
 */
public interface MoonTerrain {

    /**
     * 生成一个区块的全部方块。
     *
     * @param chunkX 区块 x
     * @param chunkZ 区块 z
     * @param sink   写方块的回调(局部 x/z,绝对 y)
     */
    void generate(int chunkX, int chunkZ, BlockSink sink);

    /** 给 /moondream terrain 和启动日志看的一句话说明。 */
    String describe();

    /**
     * 诊断:a) 这个位置"按地形引擎"应该是实心还是空气。
     *
     * <p>拿它和世界里真实的方块对比,就能判断某一格是不是被<b>别的什么</b>写进去的
     * (比如水)。不支持采样时返回 {@link Double#NaN}。</p>
     */
    default double sampleDensity(int x, int y, int z) {
        return Double.NaN;
    }
}
