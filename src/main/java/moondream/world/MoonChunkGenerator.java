package moondream.world;

import moondream.MoonDreamPlugin;
import moondream.terrain.BlockSink;
import moondream.terrain.FallbackTerrain;
import moondream.terrain.MoonTerrain;
import moondream.terrain.TerrainLoader;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

import java.util.Random;
import java.util.logging.Level;

/**
 * 月球生成器:整个地形在 {@link #generateChunkData} 里一次写完。
 *
 * <h2>为什么用老式 {@code generateChunkData} 而不是 {@code generateNoise}</h2>
 * {@code generateNoise} / {@code shouldGenerateNoise} 那套标志在 Paper 1.20.1 上的实际语义很容易踩坑
 * (踩过:结果服务端跑了原版噪声生成,月面上出现原版海洋和石头)。
 * {@code generateChunkData(World, Random, int, int, BiomeGrid)} 是<b>整块替换</b>语义:
 * 我们返回的 ChunkData 就是这个区块的全部方块,服务端不会再叠加任何原版地形。
 * DreamGenerator 的 b173 / skylands 一直用的就是这条路,在同一台服务器上验证过。
 */
public final class MoonChunkGenerator extends ChunkGenerator {

    private final MoonDreamPlugin plugin;

    private volatile MoonTerrain terrain;
    private volatile String status = "尚未初始化";
    private volatile String failure;

    public MoonChunkGenerator(MoonDreamPlugin plugin) {
        this.plugin = plugin;
    }

    public String status() {
        return this.status;
    }

    public String failure() {
        return this.failure;
    }

    /** 诊断:按地形引擎算这个位置该是实心(>0)还是空气,拿它和真实方块对比。 */
    public double sampleDensity(int x, int y, int z) {
        final MoonTerrain current = this.terrain;
        return current == null ? Double.NaN : current.sampleDensity(x, y, z);
    }

    /** 诊断:当前用哪个地形引擎(没初始化就返回 null)。 */
    public MoonTerrain terrainOrNull() {
        return this.terrain;
    }

    private MoonTerrain terrain(WorldInfo info) {
        MoonTerrain current = this.terrain;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (this.terrain != null) {
                return this.terrain;
            }
            final long seed = info.getSeed();
            final int minY = info.getMinHeight();
            final int maxY = info.getMaxHeight();
            try {
                this.terrain = TerrainLoader.create(this.plugin, seed, minY, maxY);
                this.status = this.terrain.describe();
            } catch (Throwable t) {
                this.failure = t.getClass().getSimpleName() + ": " + t.getMessage();
                this.plugin.getLogger().log(Level.SEVERE,
                        "月面地形引擎初始化失败,这个存档会退回简易末地石地形。原因见下:", t);
                this.terrain = new FallbackTerrain(seed, minY, maxY);
                this.status = "fallback(引擎初始化失败: " + this.failure + ")";
            }
            return this.terrain;
        }
    }

    /**
     * 整块替换:返回的 ChunkData 就是该区块的全部方块。
     *
     * <p>注意这个 ChunkData 初始是<b>全空气</b>,所以不存在"原版残留"的问题;
     * 要不要额外清场由 {@code terrain.wipe-foreign-blocks} 决定(默认开着,成本是几次读)。</p>
     */
    @Override
    public ChunkData generateChunkData(World world, Random random, int chunkX, int chunkZ, BiomeGrid biome) {
        final ChunkData data = createChunkData(world);
        final MoonTerrain generator = terrain(world);

        // 群系:整块都是 THE_END。生物群系按 4x4x4 存,所以每 4 格设一次就够。
        for (int x = 0; x < 16; x += 4) {
            for (int z = 0; z < 16; z += 4) {
                for (int y = world.getMinHeight(); y < world.getMaxHeight(); y += 4) {
                    biome.setBiome(x, y, z, Biome.THE_END);
                }
            }
        }

        final BlockSink sink = new BlockSink() {
            @Override
            public void set(int x, int y, int z, Material material) {
                data.setBlock(x, y, z, material);
            }

            @Override
            public void set(int x, int y, int z, org.bukkit.block.data.BlockData blockData) {
                try {
                    data.setBlock(x, y, z, blockData);
                } catch (RuntimeException ex) {
                    // 朝向/属性不合法就退回只写类型,别让区块生成挂掉
                    data.setBlock(x, y, z, blockData.getMaterial());
                }
            }

            @Override
            public void chest(int x, int y, int z, boolean lab) {
                data.setBlock(x, y, z, Material.CHEST);
                // 箱子实体/战利品表没法在生成阶段写,交给插件在区块加载后补
                MoonChunkGenerator.this.plugin.queueLootChest(
                        world.getName(),
                        (chunkX << 4) + x, y, (chunkZ << 4) + z, lab);
            }

            @Override
            public boolean isAir(int x, int y, int z) {
                try {
                    return data.getType(x, y, z) == Material.AIR;
                } catch (RuntimeException ex) {
                    return true;
                }
            }

            @Override
            public void endCity(int x, int y, int z) {
                // 原版结构件会跨区块,生成阶段写不了;交给插件在区块加载后盖
                MoonChunkGenerator.this.plugin.queueEndCity(world.getName(), x, y, z);
            }

            @Override
            public void ancientCity(int x, int y, int z) {
                // 远古城市跨区块、还要掏大洞,等区块加载后由插件在世界里挖 + 盖
                MoonChunkGenerator.this.plugin.queueAncientCity(world.getName(), x, y, z);
            }

            @Override
            public void fill(int x, int y0, int y1, int z, Material material) {
                // 一次 setRegion 写完一整段,比逐格 setBlock 快很多
                if (y1 < y0) {
                    return;
                }
                data.setRegion(x, y0, z, x + 1, y1 + 1, z + 1, material);
            }
        };

        try {
            generator.generate(chunkX, chunkZ, sink);
        } catch (Throwable t) {
            this.plugin.getLogger().log(Level.SEVERE,
                    "生成区块 " + chunkX + "," + chunkZ + " 时出错,该区块改用简易地形:", t);
            try {
                new FallbackTerrain(world.getSeed(), world.getMinHeight(), world.getMaxHeight())
                        .generate(chunkX, chunkZ, sink);
            } catch (Throwable ignored) {
                // 一个区块彻底失败也好过让区块加载抛异常
            }
        }
        return data;
    }

    @Override
    public BiomeProvider getDefaultBiomeProvider(WorldInfo worldInfo) {
        return new MoonBiomeProvider();
    }

    /**
     * 整个密度函数图是不可变的:每区块的状态都放在 {@link moondream.gen.df.Evaluator} 里,
     * 所以允许 Paper 在多线程里同时生成不同区块。
     */
    @Override
    public boolean isParallelCapable() {
        return true;
    }
}
