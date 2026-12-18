package moondream.gen.df;

import java.util.IdentityHashMap;

/**
 * 一个区块的求值上下文,对应原版的 {@code NoiseChunk}(只保留我们需要的部分)。
 *
 * <p>关键常量来自 {@code NoiseSettings}(the_moon_settings.json 里 {@code noise} 段:
 * {@code size_horizontal: 1, size_vertical: 2}),而</p>
 * <pre>
 * NoiseSettings.getCellWidth()  = QuartPos.toBlock(size_horizontal) = size_horizontal &lt;&lt; 2 = 4
 * NoiseSettings.getCellHeight() = QuartPos.toBlock(size_vertical)   = size_vertical   &lt;&lt; 2 = 8
 * cellCountXZ = 16 / cellWidth  = 4
 * cellCountY  = height / cellHeight = 384 / 8 = 48
 * noiseSizeXZ = QuartPos.fromBlock(cellCountXZ * cellWidth) = 4   → flat_cache 是 5x5 格
 * </pre>
 *
 * <p>{@code scratch} 是给各个节点放"每区块缓存"的槽:同一个 {@link DensityFunction} 实例在
 * 整个世界复用,缓存必须跟着区块走,所以放在这里而不是节点里。</p>
 */
public final class Evaluator {

    /** {@code NoiseSettings.getCellWidth()} */
    public static final int CELL_WIDTH = 4;
    /** {@code NoiseSettings.getCellHeight()} */
    public static final int CELL_HEIGHT = 8;

    public final int chunkMinX;
    public final int chunkMinZ;
    public final int minY;
    public final int maxY;

    /** 水平方向的格数,原版 {@code cellCountXZ = 16 / cellWidth} */
    public final int cellCountXZ;
    /** 垂直方向的格数,原版 {@code cellCountY = height / cellHeight} */
    public final int cellCountY;

    /**
     * 单点直采模式:跳过 {@code interpolated} 的 5x5x49 插值网格,直接对子节点求值。
     *
     * <p>只用来做"定位用"的高度估计(比如环形山坑心),不做地形方块 ——
     * 建一次网格要 1225 次深层求值,而这里只要一个 y。代价是没有三线性插值,
     * 结果和真实地表可能差一两格,对"坑挖在哪一高度"完全够用。</p>
     */
    public boolean directSampling;

    private final IdentityHashMap<Object, Object> scratch = new IdentityHashMap<Object, Object>();

    public Evaluator(int chunkMinX, int chunkMinZ, int minY, int maxY) {
        this.chunkMinX = chunkMinX;
        this.chunkMinZ = chunkMinZ;
        this.minY = minY;
        this.maxY = maxY;
        this.cellCountXZ = (maxY - minY <= 0) ? 4 : 16 / CELL_WIDTH;
        this.cellCountY = (maxY - minY) / CELL_HEIGHT;
    }

    public Object scratch(Object key) {
        return this.scratch.get(key);
    }

    public void scratch(Object key, Object value) {
        this.scratch.put(key, value);
    }
}
