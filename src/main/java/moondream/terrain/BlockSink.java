package moondream.terrain;

import org.bukkit.Material;

/**
 * 把方块写进当前区块。
 *
 * <p>{@code x}/{@code z} 是区块内局部坐标(0..15),{@code y} 是世界绝对高度。</p>
 */
public interface BlockSink {

    void set(int x, int y, int z, Material material);

    /**
     * 放一个"带战利品表"的箱子。
     *
     * <p>{@code lab = true} 对应 {@code chests/moon_lab}(实验室),否则
     * {@code chests/moon_resuply}(补给)。真正的箱子实体和 LootTable 由插件在区块加载后补上,
     * 这里只需要把方块放出来。默认实现退化成普通箱子(没有世界上下文时)。</p>
     */
    default void chest(int x, int y, int z, boolean lab) {
        set(x, y, z, Material.CHEST);
    }

    /**
     * 写一个带朝向的方块(楼梯、避雷针、按钮)。
     *
     * <p>原版这些方块都有 {@code FACING} 之类的属性,而 {@link Material} 写不出属性;
     * 所以这里多一个 {@code BlockData} 重载,默认实现丢掉属性只写类型。</p>
     */
    default void set(int x, int y, int z, org.bukkit.block.data.BlockData data) {
        set(x, y, z, data.getMaterial());
    }

    /**
     * 这一格现在是不是空气。
     *
     * <p>用来清掉"服务端先跑了一遍原版生成"留下的水/石头:我们自己按密度判断应该是空气的格子,
     * 如果里面已经有方块就抹掉。默认实现返回 true(当作空气、不清理),这样没有读能力的实现
     * 不会误删东西。</p>
     */
    default boolean isAir(int x, int y, int z) {
        return true;
    }

    /**
     * 竖着填一段连续方块({@code y0..y1} 闭区间)。
     *
     * <p>地形一列里绝大多数是"一段实心 + 上面空气",逐格 {@code setBlock} 太浪费;
     * 有批量写能力的实现(比如 {@code ChunkData#setRegion})覆盖这个方法能快几倍。</p>
     */
    default void fill(int x, int y0, int y1, int z, Material material) {
        for (int y = y0; y <= y1; y++) {
            set(x, y, z, material);
        }
    }

    /**
     * 申请在该位置生成一座末地城(原版结构件会跨区块,所以不能在生成阶段直接写,
     * 由插件在区块加载后到真实世界里盖)。
     *
     * @param x 中心方块 x(绝对坐标)
     * @param y 地面高度(结构从这里往上盖)
     * @param z 中心方块 z
     */
    default void endCity(int x, int y, int z) {
    }

    /**
     * 申请在该位置生成一座原版远古城市(在 10~50 层的地下掏大洞生成)。
     *
     * @param x 中心方块 x(绝对坐标)
     * @param y 城市底面高度
     * @param z 中心方块 z
     */
    default void ancientCity(int x, int y, int z) {
    }
}
