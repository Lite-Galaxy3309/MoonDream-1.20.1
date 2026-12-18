package moondream.world;

import moondream.MoonDreamPlugin;
import moondream.nbt.StructureRotation;
import moondream.nbt.StructureTemplate;
import moondream.terrain.BlockSink;
import moondream.terrain.NoiseTerrain;
import moondream.village.VillageAssembly;
import moondream.village.VillageBuilder;
import moondream.village.VillageLayout;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 结构"盖章":把村庄/末地城的拼装结果按区块切好,区块生成时直接写进 {@code ChunkData}。
 *
 * <h2>为什么必须这么干</h2>
 * <p>{@code ChunkGenerator#generateChunkData} <b>只能写当前这一个区块</b>。一个村庄跨几十个区块,
 * 所以"世界生成时就建好"唯一正确的做法是:每个区块生成时,只把<b>落在自己范围内</b>的那部分
 * 结构方块写进去。玩家走到哪,哪块在生成时就已经是成品 —— 这就是原版的表现,不会"长出来"。</p>
 *
 * <h2>为什么要挖</h2>
 * <p>原版是"结构先、地形后":地形按密度填的时候 {@code Beardifier} 在结构占位范围内减密度,
 * 所以房子周围天生是空的。我们是"地形先、结构后"(旧式生成器没法让地形让位),所以必须在
 * <b>填地形时</b>就把结构占位的格子跳过 —— {@link #chunk(int, int)} 返回的 {@code carve}
 * 表就是干这个的。不这么干,房子就会整座埋进山坡里(踩过的坑)。</p>
 *
 * <h2>为什么能离线算</h2>
 * <p>拼装高度全部来自地形引擎({@link NoiseTerrain#groundY}),不读世界、不加载区块,
 * 所以可以在生成线程里安全地算,也不会和区块加载互相等待。</p>
 */
public final class StructureStamper {

    /** 一块要写的方块。{@code loot} 非空表示是个箱子,要挂战利品表。 */
    public static final class Stamp {
        public final int x;
        public final int y;
        public final int z;
        public final BlockData data;
        public final String loot;

        Stamp(int x, int y, int z, BlockData data, String loot) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.data = data;
            this.loot = loot;
        }
    }

    /** 一个结构(一座村/一座城)算完的完整结果,按区块切好。 */
    private static final class SitePlan {
        /** 区块 key → 落在这个区块里的方块。 */
        final Map<Long, List<Stamp>> blocks = new HashMap<Long, List<Stamp>>();
        /** 区块 key → 512 个 int:每列 {@code [i*2]=地板 y,[i*2+1]=顶 y},0 表示这列没有结构。 */
        final Map<Long, int[]> carve = new HashMap<Long, int[]>();
        /** 区块 key → 这一列的自然地表(垫土用),key = x<<32^z。 */
        final Map<Long, Integer> ground = new HashMap<Long, Integer>();
        /** 整座结构的全部件(刷实体用)。 */
        final List<VillageLayout.PieceLayout> layouts = new ArrayList<VillageLayout.PieceLayout>();
    }

    /** 一个区块要写的东西。 */
    public static final class ChunkStamp {
        /** 512 个 int:每列 {@code [i*2]=地板 y,[i*2+1]=顶 y};0 表示这列没有结构。 */
        public final int[] carve = new int[512];
        final List<Stamp> blocks = new ArrayList<Stamp>();
        /** 每列的自然地表(垫土用),key = 世界坐标 x<<32^z。 */
        final Map<Long, Integer> ground = new HashMap<Long, Integer>();

        public boolean empty() {
            return this.blocks.isEmpty();
        }
    }

    /** 村庄起点种子(和以前 {@code startVillage} 用的完全一样,保证同一座村)。 */
    private static final long VILLAGE_SEED_SALT = 0x56494C4C41474531L;
    /** 缓存多少座结构(一座村几万个方块,别无限攒)。 */
    private static final int CACHE_SITES = 16;

    private final MoonDreamPlugin plugin;
    private final NoiseTerrain terrain;
    private final Map<String, SitePlan> cache = Collections.synchronizedMap(
            new LinkedHashMap<String, SitePlan>(16, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, SitePlan> eldest) {
                    return size() > CACHE_SITES;
                }
            });

    public StructureStamper(MoonDreamPlugin plugin, NoiseTerrain terrain) {
        this.plugin = plugin;
        this.terrain = terrain;
    }

    /* ------------------------------------------------------------------ 对外 */

    /**
     * 算出一个区块要写什么:<b>挖方表</b>(填地形时用)+ <b>方块表</b>(地形填完后写)。
     * 失败一律退化成"这个区块没有结构",绝不让区块生成挂掉。
     */
    public ChunkStamp chunk(int chunkX, int chunkZ) {
        final ChunkStamp stamp = new ChunkStamp();
        try {
            final long key = chunkKey(chunkX, chunkZ);
            for (String kind : new String[]{"village", "endcity"}) {
                // 半径 0 也已经把"结构件会伸进本区块"的出生点都算进来了
                for (int[] site : this.terrain.candidateSites(kind, chunkX, chunkZ, 0)) {
                    final SitePlan plan = planFor(kind, site[0], site[1]);
                    if (plan == null) {
                        continue;
                    }
                    final List<Stamp> blocks = plan.blocks.get(key);
                    if (blocks != null && !blocks.isEmpty()) {
                        stamp.blocks.addAll(blocks);
                    }
                    final int[] carve = plan.carve.get(key);
                    if (carve != null) {
                        for (int i = 0; i < 512; i += 2) {
                            if (carve[i] == 0) {
                                continue;
                            }
                            if (stamp.carve[i] == 0 || carve[i] < stamp.carve[i]) {
                                stamp.carve[i] = carve[i];
                            }
                            if (carve[i + 1] > stamp.carve[i + 1]) {
                                stamp.carve[i + 1] = carve[i + 1];
                            }
                        }
                    }
                    stamp.ground.putAll(plan.ground);
                }
            }
        } catch (Throwable t) {
            this.plugin.getLogger().warning("算结构盖章失败(区块 " + chunkX + "," + chunkZ
                    + ",该区块不盖结构):" + t);
            return new ChunkStamp();
        }
        return stamp;
    }

    /** 地形填完之后,把结构方块写进去,并把底板下面缺的土垫上。 */
    public int place(ChunkStamp stamp, int chunkX, int chunkZ, BlockSink sink) {
        if (stamp == null || stamp.empty()) {
            return 0;
        }
        int placed = 0;
        // 先垫土:结构件底面以下的空档补末地石,免得房子悬空(原版 beard_thin)
        for (int i = 0; i < 256; i++) {
            final int floor = stamp.carve[i];
            if (floor == 0) {
                continue;
            }
            final int lx = i / 16;
            final int lz = i % 16;
            final Integer ground = stamp.ground.get(key((chunkX << 4) + lx, (chunkZ << 4) + lz));
            if (ground == null) {
                continue;
            }
            for (int y = floor - 1; y > ground.intValue(); y--) {
                sink.set(lx, y, lz, Material.END_STONE);
            }
        }
        for (Stamp block : stamp.blocks) {
            final int lx = block.x - (chunkX << 4);
            final int lz = block.z - (chunkZ << 4);
            if (lx < 0 || lx > 15 || lz < 0 || lz > 15) {
                continue;
            }
            try {
                if (block.data == null) {
                    sink.set(lx, block.y, lz, Material.CHEST);
                } else {
                    sink.set(lx, block.y, lz, block.data);
                }
                if (block.loot != null) {
                    this.plugin.queueLootChest(worldName(), block.x, block.y, block.z, block.loot);
                }
                placed++;
            } catch (Throwable ignored) {
                // 单个方块写不进去就跳过,别影响整块
            }
        }
        return placed;
    }

    /** 某座结构的全部件(刷村民/铁傀儡用)。{@code site*} 是方块坐标。 */
    public List<VillageLayout.PieceLayout> villageLayouts(int siteX, int siteZ) {
        final SitePlan plan = planFor("village", siteX >> 4, siteZ >> 4);
        return plan == null ? Collections.<VillageLayout.PieceLayout>emptyList() : plan.layouts;
    }

    /* ------------------------------------------------------------------ 拼装 */

    /**
     * @param chunkX 出生区块的区块坐标
     * @param chunkZ 出生区块的区块坐标
     */
    private SitePlan planFor(String kind, int chunkX, int chunkZ) {
        final int[] site = "village".equals(kind)
                ? this.terrain.villageSite(chunkX, chunkZ)
                : this.terrain.endCitySite(chunkX, chunkZ);
        if (site == null) {
            return null;
        }
        final String key = kind + ':' + site[0] + ':' + site[2];
        SitePlan plan = this.cache.get(key);
        if (plan != null) {
            return plan;
        }
        try {
            plan = "village".equals(kind)
                    ? villagePlan(site[0], site[1], site[2])
                    : endCityPlan(site[0], site[1], site[2]);
        } catch (Throwable t) {
            this.plugin.getLogger().warning("拼装结构失败(" + key + "):" + t);
            return null;
        }
        this.cache.put(key, plan);
        return plan;
    }

    private SitePlan villagePlan(int siteX, int siteY, int siteZ) {
        final VillageBuilder builder = this.plugin.villageBuilder();
        final SitePlan plan = new SitePlan();
        if (builder == null) {
            return plan;
        }
        final VillageLayout.Heights heights = new VillageLayout.Heights() {
            @Override
            public int firstFreeHeight(int x, int z) {
                return StructureStamper.this.terrain.groundY(x, z);
            }
        };
        final long seed = this.terrain.worldSeed() ^ ((long) siteX * 341873128712L)
                ^ ((long) siteZ * 132897987541L) ^ VILLAGE_SEED_SALT;
        final List<VillageAssembly.Piece> pieces = builder.plan(seed, siteX, siteZ, heights);
        for (VillageAssembly.Piece piece : pieces) {
            plan.layouts.add(builder.layout(piece, heights));
        }
        for (VillageLayout.PieceLayout layout : plan.layouts) {
            for (VillageLayout.Block block : layout.structure) {
                addBlock(plan, block.x, block.y, block.z, block.state, lootTable(block));
                if (block.air()) {
                    continue;
                }
                addCarve(plan, block.x, block.z, block.y, block.y);
            }
            for (VillageLayout.Block block : layout.attached) {
                addBlock(plan, block.x, block.y, block.z, block.state, lootTable(block));
            }
        }
        return plan;
    }

    private SitePlan endCityPlan(int centerX, int y, int centerZ) {
        final SitePlan plan = new SitePlan();
        final long seed = this.terrain.worldSeed() ^ ((long) centerX * 341873128712L)
                ^ ((long) centerZ * 132897987541L);
        final List<moondream.terrain.EndCityAssembly.Piece> pieces =
                moondream.terrain.EndCityAssembly.plan(seed, centerX, y, centerZ, 64,
                        new moondream.terrain.EndCityAssembly.Sizes() {
                            @Override
                            public int[] of(String name) {
                                final StructureTemplate template = StructureStamper.this.plugin.structureTemplate(name);
                                return template == null ? null : new int[]{template.sizeX, template.sizeZ};
                            }
                        });
        for (moondream.terrain.EndCityAssembly.Piece piece : pieces) {
            final StructureTemplate template = this.plugin.structureTemplate(piece.name);
            if (template == null) {
                continue;
            }
            stampTemplate(plan, template, piece.x, piece.y, piece.z, piece.rotation, piece.overwrite);
        }
        return plan;
    }

    /** 按 {@code placeTemplate} 的规则把一件模板摊成方块列表。 */
    private void stampTemplate(SitePlan plan, StructureTemplate template,
                               int originX, int originY, int originZ, int rotation, boolean overwrite) {
        final int top = originY + template.sizeY;
        for (int[] block : template.blocks) {
            final String rawState = template.palette[block[3]];
            if (!overwrite && "minecraft:air".equals(rawState)) {
                continue;
            }
            if (rawState.startsWith("minecraft:structure_block") || rawState.startsWith("minecraft:jigsaw")
                    || rawState.startsWith("minecraft:barrier") || rawState.startsWith("minecraft:structure_void")) {
                continue;
            }
            if ("minecraft:air".equals(rawState)) {
                continue;
            }
            final int[] xz = StructureRotation.rotatePivot(block[0], block[2], rotation);
            final int x = originX + xz[0];
            final int y = originY + block[1];
            final int z = originZ + xz[1];
            final String state = StructureRotation.rotateState(rawState, rotation);
            final boolean chest = state.startsWith("minecraft:chest") || state.startsWith("minecraft:trapped_chest");
            addBlock(plan, x, y, z, state, chest ? "minecraft:chests/end_city_treasure" : null);
            addCarve(plan, x, z, originY, top);
        }
    }

    /* ------------------------------------------------------------------ 分组 */

    private void addBlock(SitePlan plan, int x, int y, int z, String state, String loot) {
        if (state == null) {
            return;
        }
        final BlockData data;
        try {
            data = Bukkit.createBlockData(state);
        } catch (Throwable t) {
            return;
        }
        final long chunk = chunkKey(x >> 4, z >> 4);
        List<Stamp> list = plan.blocks.get(chunk);
        if (list == null) {
            list = new ArrayList<Stamp>(512);
            plan.blocks.put(chunk, list);
        }
        list.add(new Stamp(x, y, z, data, loot));
    }

    private void addCarve(SitePlan plan, int x, int z, int floorY, int topY) {
        final long chunk = chunkKey(x >> 4, z >> 4);
        int[] carve = plan.carve.get(chunk);
        if (carve == null) {
            carve = new int[512];
            plan.carve.put(chunk, carve);
        }
        final int index = ((x & 15) * 16 + (z & 15)) * 2;
        if (carve[index] == 0 || floorY < carve[index]) {
            carve[index] = floorY;
        }
        if (topY > carve[index + 1]) {
            carve[index + 1] = topY;
        }
        if (!plan.ground.containsKey(key(x, z))) {
            plan.ground.put(key(x, z), Integer.valueOf(this.terrain.groundY(x, z)));
        }
    }

    private static String lootTable(VillageLayout.Block block) {
        if (block.nbt == null) {
            return null;
        }
        final Object value = block.nbt.get("LootTable");
        if (!(value instanceof String)) {
            return null;
        }
        final String table = (String) value;
        return table.isEmpty() ? null : table;
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xFFFFFFFFL);
    }

    private static Long key(int x, int z) {
        return Long.valueOf(((long) x << 32) ^ (z & 0xFFFFFFFFL));
    }

    private String worldName() {
        return this.plugin.worldName();
    }
}
