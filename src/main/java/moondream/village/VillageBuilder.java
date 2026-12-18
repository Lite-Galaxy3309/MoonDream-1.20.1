package moondream.village;

import moondream.MoonDreamPlugin;

import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Horse;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Villager;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.loot.LootTable;
import org.bukkit.loot.Lootable;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Level;

/**
 * 把"拼装结果"真正写进月球世界:方块、垫土、feature(树/花/干草堆)、村民/铁傀儡/动物、箱子战利品。
 *
 * <p>和末地城那套({@code MoonDreamPlugin#placeTemplate})的区别在于:</p>
 * <ul>
 *   <li>村庄结构件里的 <b>air 也要写</b> —— 原版 {@code StructureTemplate#placeInWorld} 就是这么做的,
 *       不写的话房子内部会被山体/末地石塞满。</li>
 *   <li>街道({@code terrain_matching})要<b>逐列贴地</b>,同一件里每格的 y 都可能不同。</li>
 *   <li>rigid 件底下要<b>垫土</b>(原版 {@code beard_thin}),不然坡上的房子会悬空。</li>
 *   <li>jigsaw 方块换成 {@code final_state},不能留在墙上。</li>
 *   <li>实体(村民、铁傀儡、猫、马、羊)跟着结构件刷出来。</li>
 * </ul>
 */
public final class VillageBuilder {

    /** 结构件在 jar 里的目录(和 {@code data/minecraft/structures/} 同构)。 */
    private static final String STRUCTURE_ROOT = "village/structures/";
    /** 起始池:平原村庄的市中心。 */
    private static final String START_POOL = "minecraft:village/plains/town_centers";
    /** 原版 {@code village_plains}:size 6 / max_distance_from_center 80 / expansion hack。 */
    public static final int MAX_DEPTH = 6;
    public static final int MAX_DISTANCE = 80;
    public static final boolean EXPANSION_HACK = true;

    private final MoonDreamPlugin plugin;
    private final VillagePools pools;
    private final boolean zombieVariants;

    /** 结构件缓存(名字 → 模板,读失败缓存 null 免得反复报警)。 */
    private final Map<String, VillageTemplate> templates = new HashMap<String, VillageTemplate>();
    /** 方块状态缓存(几百个状态串反复用,createBlockData 不便宜)。 */
    private final Map<String, BlockData> blockData = new HashMap<String, BlockData>();
    /** 只报一次的警告(缺结构件、方块名不认识)。 */
    private final java.util.Set<String> warned = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    public VillageBuilder(MoonDreamPlugin plugin) {
        this.plugin = plugin;
        this.zombieVariants = plugin.getConfig().getBoolean("village.zombie-variants", false);
        this.pools = new VillagePools(new VillagePools.Resources() {
            @Override
            public InputStream open(String path) {
                return VillageBuilder.this.plugin.getResource(path);
            }
        }, this.zombieVariants);
    }

    /** 模板池(给 /moondream 诊断用)。 */
    public VillagePools pools() {
        return this.pools;
    }

    /** 关掉僵尸村庄后,池子里的僵尸元件会被丢掉 —— 这样一定有活村民和铁傀儡。 */
    public boolean zombieVariants() {
        return this.zombieVariants;
    }

    /** 读一个结构件(带缓存)。名字是 {@code village/plains/houses/xxx} 这种不带命名空间的。 */
    public VillageTemplate template(String name) {
        if (name == null) {
            return null;
        }
        if (this.templates.containsKey(name)) {
            return this.templates.get(name);
        }
        final String path = STRUCTURE_ROOT + name + ".nbt";
        try (InputStream in = this.plugin.getResource(path)) {
            if (in == null) {
                warnOnce(path, "插件里没有村庄结构件:" + path);
                this.templates.put(name, null);
                return null;
            }
            final VillageTemplate template = VillageTemplate.load(name, in);
            this.templates.put(name, template);
            return template;
        } catch (Throwable t) {
            warnOnce(path, "读村庄结构件 " + path + " 失败:" + t);
            this.templates.put(name, null);
            return null;
        }
    }

    /* ------------------------------------------------------------------ 拼装 */

    /**
     * 拼一座村庄。{@code startX}/{@code startZ} 是起始区块的最小角(原版
     * {@code JigsawStructure} 的 {@code blockPos},{@code start_height: absolute 0})。
     *
     * <p>结果的布局只和 (种子, startX, startZ, 地形高度) 有关,所以重启服务器之后
     * 能重新算出<b>完全一样</b>的村庄(箱子重新掷也不会有第二个村庄)。</p>
     *
     * @param heights "地表 + 1" 的高度来源(插件用世界高度图,探针用地形引擎采样)
     */
    public List<VillageAssembly.Piece> plan(long seed, int startX, int startZ,
                                            final VillageLayout.Heights heights) {
        final VillageAssembly.Source source = new VillageAssembly.Source() {
            @Override
            public VillageTemplate template(String name) {
                return VillageBuilder.this.template(name);
            }

            @Override
            public int firstFreeHeight(int x, int z) {
                return heights.firstFreeHeight(x, z);
            }
        };
        return VillageAssembly.plan(this.pools, source, seed, startX, startZ,
                MAX_DEPTH, EXPANSION_HACK, MAX_DISTANCE);
    }

    /** 起始池名字(写日志用)。 */
    public String startPool() {
        return START_POOL;
    }

    /**
     * 通用拼图入口(村庄 / 远古城市共用):指定起始池、深度、最大半径。
     *
     * @param heights "地表 + 1" 的高度来源;远古城市传一个恒定的 Y+1 就等价于"固定高度生成"
     */
    public List<VillageAssembly.Piece> planJigsaw(long seed, int startX, int startZ,
                                                 final VillageLayout.Heights heights,
                                                 String startPoolId, int maxDepth,
                                                 boolean expansionHack, int maxDistance) {
        final VillageAssembly.Source source = new VillageAssembly.Source() {
            @Override
            public VillageTemplate template(String name) {
                return VillageBuilder.this.template(name);
            }

            @Override
            public int firstFreeHeight(int x, int z) {
                return heights.firstFreeHeight(x, z);
            }
        };
        return VillageAssembly.plan(this.pools, source, seed, startX, startZ,
                maxDepth, expansionHack, maxDistance, startPoolId);
    }

    /** 只写方块(可选垫土),远古城市用不到垫土(会把地下堵死)。 */
    public int placeLayoutBlocks(World world, VillageLayout.PieceLayout layout, boolean beard) {
        int placed = writeAttached(world, layout.structure, false);
        placed += writeAttached(world, layout.attached, true);
        if (beard) {
            placeBeard(world, layout);
        }
        if (layout.feature != null) {
            placeFeature(world, layout);
        }
        return placed;
    }

    /** 展开一件:要写哪些方块、刷哪些实体。 */
    public VillageLayout.PieceLayout layout(VillageAssembly.Piece piece, VillageLayout.Heights heights) {
        return VillageLayout.build(piece, template(piece.template()), heights);
    }

    /* ------------------------------------------------------------------ 写世界 */

    /**
     * 把一件写进世界(方块 + 垫土 + feature + 实体)。
     *
     * @return 写下去的方块数(含 air)
     */
    public int place(World world, VillageLayout.PieceLayout layout) {
        final int placed = placeBlocks(world, layout);
        spawnEntities(world, layout);
        return placed;
    }

    /**
     * 挖开这一件占的地:结构件<b>地板以上</b>的地形全清掉。
     *
     * <p>必须先挖再放(而且整座村的件都挖完再统一放),否则后挖的件会把先放好的屋顶挖没。
     * 每列用自己那一列的<b>最低结构方块</b>当地板 —— 街道是按地形走的,
     * 房子是整件平移的,两种都能对上。</p>
     *
     * @return 挖掉的方块数
     */
    public int carvePiece(World world, VillageLayout.PieceLayout layout) {
        if (layout.structure.isEmpty()) {
            return 0;
        }
        final Map<Long, Integer> floors = new HashMap<Long, Integer>();
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (VillageLayout.Block block : layout.structure) {
            final Long key = Long.valueOf(((long) block.x << 32) ^ (block.z & 0xFFFFFFFFL));
            final Integer current = floors.get(key);
            if (current == null || block.y < current.intValue()) {
                floors.put(key, Integer.valueOf(block.y));
            }
            if (block.x < minX) {
                minX = block.x;
            }
            if (block.x > maxX) {
                maxX = block.x;
            }
            if (block.z < minZ) {
                minZ = block.z;
            }
            if (block.z > maxZ) {
                maxZ = block.z;
            }
            if (block.y > maxY) {
                maxY = block.y;
            }
        }
        // 往上多清 2 格:屋顶上方不该还压着土
        return moondream.world.TerrainCarver.carveColumns(world, floors, minX, minZ, maxX, maxZ, maxY + 2);
    }

    /**
     * 只写方块(含垫土和 feature),不刷实体。
     *
     * <p>拆开是因为整座村庄有几十件:方块可以分几 tick 慢慢放,实体必须等
     * 所有地板都放完了再刷,不然会掉进还没铺好的坑里。</p>
     */
    public int placeBlocks(World world, VillageLayout.PieceLayout layout) {
        int placed = 0;
        placed += writeAttached(world, layout.structure, false);
        placed += writeAttached(world, layout.attached, true);
        placeBeard(world, layout);
        if (layout.feature != null) {
            placeFeature(world, layout);
        }
        return placed;
    }

    /** 刷这一件里的实体(村民/铁傀儡/动物)。 */
    public int spawnEntities(World world, VillageLayout.PieceLayout layout) {
        int spawned = 0;
        for (VillageLayout.Entity entity : layout.entities) {
            if (spawn(world, entity)) {
                spawned++;
            }
        }
        return spawned;
    }

    /** 先写结构块,再写依附块;顺手把箱子的战利品表挂上。 */
    private int writeAttached(World world, List<VillageLayout.Block> blocks, boolean attachedPass) {
        int placed = 0;
        final int minY = world.getMinHeight();
        final int maxY = world.getMaxHeight();
        for (VillageLayout.Block target : blocks) {
            if (target.y <= minY || target.y >= maxY) {
                continue;
            }
            final Block block = world.getBlockAt(target.x, target.y, target.z);
            try {
                if (target.air()) {
                    // 原版也写 air:房子内部的空气必须清出来
                    block.setType(Material.AIR, false);
                    placed++;
                    continue;
                }
                final BlockData data = blockData(target.state);
                if (data == null) {
                    continue;
                }
                block.setBlockData(data, false);
                placed++;
                if (target.nbt != null && !attachedPass) {
                    applyBlockNbt(world, block, target);
                }
            } catch (Throwable t) {
                warnOnce("place:" + target.state, "写村庄方块失败 " + target + ":" + t);
            }
        }
        return placed;
    }

    /** 方块状态串 → BlockData,不认识的方块退回"只写类型",再不行就跳过。 */
    private BlockData blockData(String state) {
        final BlockData cached = this.blockData.get(state);
        if (cached != null) {
            return cached;
        }
        try {
            final BlockData data = Bukkit.createBlockData(state);
            this.blockData.put(state, data);
            return data;
        } catch (Throwable ignored) {
            // 属性不合法(1.20.1 删了的属性):去掉属性只留方块类型
            final int bracket = state.indexOf('[');
            final String bare = bracket < 0 ? state : state.substring(0, bracket);
            try {
                final BlockData data = Bukkit.createBlockData(bare);
                warnOnce("state:" + state, "方块状态不合法,退回纯类型:" + state + " → " + bare);
                this.blockData.put(state, data);
                return data;
            } catch (Throwable second) {
                warnOnce("state0:" + state, "不认识的方块,跳过:" + state);
                this.blockData.put(state, null);
                return null;
            }
        }
    }

    /**
     * 垫土(原版 {@code beard_thin} + {@code GravityProcessor}):把结构件底下悬空的那几格补成末地石。
     *
     * <p>原版是用一个 24³ 的密度核({@code Beardifier},半径 12)往下堆,只填空气;
     * 这里按"结构件影子范围 + 最多往下 12 格"实现,效果一样但便宜得多 ——
     * 不覆盖已有的地形,免得把山洞糊住。</p>
     */
    private void placeBeard(World world, VillageLayout.PieceLayout layout) {
        if (layout.beardBaseY == Integer.MIN_VALUE
                || layout.beardMinX > layout.beardMaxX || layout.beardMinZ > layout.beardMaxZ) {
            return;
        }
        final int minY = world.getMinHeight();
        for (int x = layout.beardMinX; x <= layout.beardMaxX; x++) {
            for (int z = layout.beardMinZ; z <= layout.beardMaxZ; z++) {
                int filled = 0;
                for (int y = layout.beardBaseY; y > minY && filled < 12; y--) {
                    final Block block = world.getBlockAt(x, y, z);
                    final Material type = block.getType();
                    if (type.isSolid() && !type.isAir()) {
                        break;      // 踩到实地了,后面不用填
                    }
                    if (!type.isAir()) {
                        break;      // 水/岩浆之类不碰
                    }
                    block.setType(Material.END_STONE, false);
                    filled++;
                }
            }
        }
    }

    /* ------------------------------------------------------------------ feature(树/花/干草堆) */

    /**
     * 原版 {@code feature_pool_element}:在连接点正下方长一棵橡树 / 撒一片花 / 堆一堆干草。
     *
     * <p>1.20.1 的 {@code minecraft:oak}、{@code place_on_grass} 那套 feature 依赖
     * surface rule 造出来的草方块,月球上全是末地石,直接照搬会长在末地石上然后被弹掉,
     * 所以这里按原版形状自己搭:树干 + 球形树冠、草方块 + 花、干草方块堆。</p>
     */
    private void placeFeature(World world, VillageLayout.PieceLayout layout) {
        final String feature = layout.feature;
        final int x = layout.featureX;
        final int y = layout.featureY;      // 地表 + 1(原版 feature 的 origin)
        final int z = layout.featureZ;
        final Random random = new Random(world.getSeed()
                ^ ((long) x * 341873128712L) ^ ((long) z * 132897987541L) ^ y);
        try {
            if (feature.endsWith("oak")) {
                placeOak(world, x, y, z, random);
            } else if (feature.endsWith("flower_plain")) {
                placeFlowers(world, x, y, z, random);
            } else if (feature.endsWith("pile_hay")) {
                placeHayPile(world, x, y, z, random);
            }
            // 别的 feature(以后加池子才会遇到)先不做
        } catch (Throwable t) {
            warnOnce("feature:" + feature, "生成村庄 feature 失败:" + feature + " " + t);
        }
    }

    /** 原版 oak:树干 4~6 格,标准"两层大、两层小"的球形树冠。 */
    private void placeOak(World world, int x, int y, int z, Random random) {
        final int trunk = 4 + random.nextInt(3);         // 4..6
        for (int i = 0; i < trunk; i++) {
            world.getBlockAt(x, y + i, z).setType(Material.OAK_LOG, false);
        }
        final int top = y + trunk;
        // 下面两层半径 2(去角),上面两层半径 1
        for (int dy = -2; dy <= 1; dy++) {
            final int radius = dy <= -1 ? 2 : 1;
            final int edge = radius - (dy <= -2 ? 1 : 0);
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.abs(dx) == radius && Math.abs(dz) == radius) {
                        continue;               // 四个角不铺,更像原版
                    }
                    if (Math.abs(dx) > edge && Math.abs(dz) > edge) {
                        continue;
                    }
                    final Block leaf = world.getBlockAt(x + dx, top + dy, z + dz);
                    if (leaf.getType().isAir()) {
                        leaf.setType(Material.OAK_LEAVES, false);
                    }
                }
            }
        }
        // 顶上再来一小圈,别是个平头
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                final Block leaf = world.getBlockAt(x + dx, top + 1, z + dz);
                if (leaf.getType().isAir() && random.nextInt(4) != 0) {
                    leaf.setType(Material.OAK_LEAVES, false);
                }
            }
        }
        world.getBlockAt(x, top, z).setType(Material.OAK_LOG, false);
    }

    /** 原版 flower_plain:草丛 + 一朵花,铺在 3x3 里;末地石不支持花,先铺一层草方块。 */
    private void placeFlowers(World world, int x, int y, int z, Random random) {
        final Material[] flowers = {Material.DANDELION, Material.POPPY, Material.OXEYE_DAISY,
                Material.CORNFLOWER, Material.AZURE_BLUET};
        final int count = 3 + random.nextInt(4);         // 3..6 朵
        for (int i = 0; i < count; i++) {
            final int dx = random.nextInt(3) - 1;
            final int dz = random.nextInt(3) - 1;
            final Block ground = world.getBlockAt(x + dx, y - 1, z + dz);
            final Block above = world.getBlockAt(x + dx, y, z + dz);
            if (!above.getType().isAir()) {
                continue;
            }
            // 花只能长在草/土上:-1 换成草方块,上面再放花
            ground.setType(Material.GRASS_BLOCK, false);
            above.setType(flowers[random.nextInt(flowers.length)], false);
        }
    }

    /** 原版 pile_hay:3x3 范围内随机堆 3~8 块干草。 */
    private void placeHayPile(World world, int x, int y, int z, Random random) {
        final int count = 3 + random.nextInt(6);
        for (int i = 0; i < count; i++) {
            final int dx = random.nextInt(3) - 1;
            final int dz = random.nextInt(3) - 1;
            final int height = random.nextInt(2);         // 0 或 1,少数地方叠两层
            for (int dy = 0; dy <= height; dy++) {
                final Block block = world.getBlockAt(x + dx, y + dy, z + dz);
                if (!block.getType().isAir()) {
                    break;
                }
                block.setType(Material.HAY_BLOCK, false);
            }
        }
    }

    /* ------------------------------------------------------------------ 方块 NBT / 战利品 */

    /** 箱子挂原版战利品表;告示牌之类暂时不写文字(村里没有带字的告示牌)。 */
    private void applyBlockNbt(World world, Block block, VillageLayout.Block target) {
        final Object loot = target.nbt.get("LootTable");
        if (!(loot instanceof String)) {
            return;
        }
        String id = (String) loot;
        if (id.indexOf(':') < 0) {
            id = "minecraft:" + id;
        }
        final NamespacedKey key = NamespacedKey.fromString(id);
        final LootTable table = key == null ? null : Bukkit.getLootTable(key);
        if (table == null) {
            warnOnce("loot:" + id, "找不到战利品表 " + id + "(箱子会空着)");
            return;
        }
        try {
            final BlockState state = block.getState();
            if (state instanceof Lootable) {
                final Lootable lootable = (Lootable) state;
                final long seed = ((long) target.x * 341873128712L) ^ ((long) target.z * 132897987541L)
                        ^ target.y ^ world.getSeed();
                lootable.setLootTable(table, seed);
                state.update(true, false);
            }
        } catch (Throwable t) {
            warnOnce("lootfail:" + id, "给村庄箱子挂战利品表失败:" + t);
        }
    }

    /* ------------------------------------------------------------------ 实体 */

    /** 结构件自带的实体:村民、铁傀儡、猫、马、牛羊猪鸡。 */
    private boolean spawn(World world, VillageLayout.Entity entity) {
        final EntityType type = entityType(entity.id);
        if (type == null) {
            warnOnce("entity:" + entity.id, "不认识的村庄实体,跳过:" + entity.id);
            return false;
        }
        try {
            final Location location = new Location(world, entity.x, entity.y, entity.z);
            // 别在已经加载的区块里重复刷:同一个位置已经有同种生物就算了
            boolean exists = false;
            for (Entity candidate : world.getNearbyEntities(location, 0.75D, 1.5D, 0.75D)) {
                if (candidate.getType() == type) {
                    exists = true;
                    break;
                }
            }
            if (exists) {
                return false;
            }
            final Entity spawned = world.spawnEntity(location, type);
            if (spawned == null) {
                return false;
            }
            configure(spawned, entity);
            if (spawned instanceof LivingEntity) {
                final LivingEntity living = (LivingEntity) spawned;
                // 原版结构生成的生物都带 PersistenceRequired,不会因为离得远被清掉
                living.setRemoveWhenFarAway(false);
            }
            return true;
        } catch (Throwable t) {
            warnOnce("spawn:" + entity.id, "刷村庄实体失败 " + entity + ":" + t);
            return false;
        }
    }

    /** 按原版 NBT 配好生物的样子(职业/颜色/花纹/幼年)。 */
    private void configure(Entity entity, VillageLayout.Entity source) {
        if (entity instanceof Villager) {
            final Villager villager = (Villager) entity;
            final Map<String, Object> data = VillageTemplate.castMap(source.nbt.get("VillagerData"));
            final String type = stringTag(data, "type", "minecraft:plains");
            villager.setVillagerType(villagerType(type));
            villager.setProfession(Villager.Profession.NONE);
            final int level = intTag(data, "level", 1);
            villager.setVillagerLevel(Math.max(1, Math.min(5, level)));
            if (intTag(source.nbt, "Age", 0) < 0) {
                villager.setBaby();
            }
            villager.setPersistent(true);
            return;
        }
        if (entity instanceof ZombieVillager) {
            ((ZombieVillager) entity).setPersistent(true);
            if (intTag(source.nbt, "Age", 0) < 0) {
                ((Ageable) entity).setBaby();
            }
            return;
        }
        if (entity instanceof IronGolem) {
            // 村民自己造的傀儡:PlayerCreated=0,不会攻击玩家
            ((IronGolem) entity).setPlayerCreated(false);
            ((IronGolem) entity).setPersistent(true);
            return;
        }
        if (entity instanceof Cat) {
            ((Cat) entity).setCatType(catType(stringTag(source.nbt, "variant", "minecraft:black")));
            ((Cat) entity).setPersistent(true);
            return;
        }
        if (entity instanceof Horse) {
            final int variant = intTag(source.nbt, "Variant", 0);
            final Horse horse = (Horse) entity;
            horse.setColor(horseColor(variant & 0xFF));
            horse.setStyle(horseStyle((variant >> 8) & 0xFF));
            horse.setPersistent(true);
            return;
        }
        if (entity instanceof Sheep) {
            final int color = intTag(source.nbt, "Color", 0) & 15;
            ((Sheep) entity).setColor(DyeColor.values()[color]);
            ((Sheep) entity).setPersistent(true);
            return;
        }
        if (entity instanceof Ageable) {
            if (intTag(source.nbt, "Age", 0) < 0) {
                ((Ageable) entity).setBaby();
            }
            ((Ageable) entity).setPersistent(true);
        }
    }

    private static EntityType entityType(String id) {
        final String bare = VillagePools.stripNamespace(id).toUpperCase(java.util.Locale.ROOT);
        try {
            return EntityType.valueOf(bare);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static Villager.Type villagerType(String id) {
        final String bare = VillagePools.stripNamespace(id).toUpperCase(java.util.Locale.ROOT);
        for (Villager.Type type : Villager.Type.values()) {
            if (type.name().equals(bare) || type.getKey().getKey().equalsIgnoreCase(
                    VillagePools.stripNamespace(id))) {
                return type;
            }
        }
        return Villager.Type.PLAINS;
    }

    private static Cat.Type catType(String id) {
        final String bare = VillagePools.stripNamespace(id).toUpperCase(java.util.Locale.ROOT);
        for (Cat.Type type : Cat.Type.values()) {
            if (type.name().equals(bare)) {
                return type;
            }
        }
        // 原版的 british_shorthair 在 Bukkit 里叫 BRITISH_SHORTHAIR,已经能对上;
        // 这里兜个底,免得以后改名字导致 NPE
        for (Cat.Type type : Cat.Type.values()) {
            if (type.name().replace("_", "").equals(bare.replace("_", ""))) {
                return type;
            }
        }
        return Cat.Type.BLACK;
    }

    private static Horse.Color horseColor(int id) {
        final Horse.Color[] values = Horse.Color.values();
        return values[Math.floorMod(id, values.length)];
    }

    private static Horse.Style horseStyle(int id) {
        final Horse.Style[] values = Horse.Style.values();
        return values[Math.floorMod(id, values.length)];
    }

    private static int intTag(Map<String, Object> nbt, String key, int fallback) {
        final Object value = nbt == null ? null : nbt.get(key);
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    private static String stringTag(Map<String, Object> nbt, String key, String fallback) {
        final Object value = nbt == null ? null : nbt.get(key);
        return value instanceof String ? (String) value : fallback;
    }

    private void warnOnce(String key, String message) {
        if (this.warned.add(key)) {
            this.plugin.getLogger().log(Level.WARNING, message);
        }
    }

    /** 调试:某个池子里有哪些元件。 */
    public List<String> describePool(String id) {
        final VillagePools.Pool pool = this.pools.get(id);
        if (pool == null) {
            return Collections.emptyList();
        }
        final List<String> lines = new ArrayList<String>();
        for (VillagePools.Element element : pool.templates) {
            lines.add(element.toString());
        }
        return lines;
    }
}
