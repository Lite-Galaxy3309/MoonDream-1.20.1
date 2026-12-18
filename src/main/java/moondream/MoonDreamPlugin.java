package moondream;

import moondream.terrain.TerrainLoader;
import moondream.world.MoonChunkGenerator;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MoonDream:自己管一个月球世界,不依赖 DreamGenerator / SkyLands。
 *
 * <p>职责只有四件事:</p>
 * <ol>
 *   <li>用自带的 {@link MoonChunkGenerator} 建/加载月球世界</li>
 *   <li>睡觉概率判定 → 送进去</li>
 *   <li>死亡 / 掉出虚空 → 送回进月球之前的位置</li>
 *   <li>进月球前的坐标落盘,重启后不会把人丢在月球里出不来</li>
 * </ol>
 *
 * <p>地形不在这里:交给 {@link TerrainLoader}。它优先解释 the_moon 的
 * density_function JSON,失败时退回简易末地石地形,并把原因写进 {@link #terrainStatus()}。</p>
 */
public final class MoonDreamPlugin extends JavaPlugin {

    /** 构建标记,打在 /moondream status 里,方便确认服务器上跑的是不是最新的 jar。 */
    public static final String BUILD_TAG = "moon-2026-10-26-d (LAVA + 贴身放置 + 城市铺底末地石)";

    /** 进月球之前的落点。用世界名 + 坐标存,不直接存 World 引用,重载世界也不会失效。 */
    public static final class ReturnPoint {
        public final String world;
        public final double x;
        public final double y;
        public final double z;
        public final float yaw;
        public final float pitch;

        ReturnPoint(String world, double x, double y, double z, float yaw, float pitch) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
        }

        /** 世界没加载时返回 null,调用方自己兜底。 */
        public Location toLocation() {
            World target = Bukkit.getWorld(this.world);
            if (target == null) {
                return null;
            }
            return new Location(target, this.x, this.y, this.z, this.yaw, this.pitch);
        }
    }

    private final Map<UUID, ReturnPoint> returnPoints = new ConcurrentHashMap<UUID, ReturnPoint>();

    private File returnFile;
    private volatile World moonWorld;
    private volatile MoonChunkGenerator generator;
    private BukkitTask voidGuard;
    private BukkitTask heightGuard;

    /**
     * y 高度触发用:传送走之后先"解除武装",等玩家掉到阈值以下再重新武装,
     * 否则从月球回来时落点本来就高于阈值,会被立刻again送进去,形成死循环。
     */
    private final java.util.Set<UUID> heightDisarmed = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 轨道进近的缓降控制器 */
    private final Descent descent = new Descent(this);

    /** 世界名被别的插件占用了(生成器不是我们的),这时拒绝把玩家送进去。 */
    private volatile boolean worldConflict;
    private volatile boolean conflictLogged;
    /** 最近一次建世界失败的原因,给 /moondream status 和玩家提示用。 */
    private volatile String worldFailure;
    /** <world>/moondream-world.txt:证明这个文件夹是 MoonDream 自己第一次生成的。 */
    private static final String MARKER_FILE = "moondream-world.txt";
    /** 存档里没有标记文件 = 以前被别的生成器写过,旧区块不会重写。 */
    private volatile boolean worldForeign;
    /** 进月球失败时给玩家的提示冷却,避免每 0.5 秒刷屏。 */
    private final java.util.Map<UUID, Long> enterFailureShown = new java.util.concurrent.ConcurrentHashMap<UUID, Long>();

    /**
     * 生成阶段只能写方块、写不了 BlockEntity,所以月面基地的箱子先记下来,
     * 等区块加载后再由 {@link #tickLootChests()} 挂上原版战利品表。
     */
    private final java.util.Queue<LootChest> pendingChests =
            new java.util.concurrent.ConcurrentLinkedQueue<LootChest>();
    private volatile boolean lootTableMissingLogged;
    /** 末地城刚挖掉了多少格地形(只用来打日志)。 */
    private int carvedEndCity;

    /** 一个待处理的箱子。attempts 用来避免区块一直不加载时无限重试。 */
    private record LootChest(String world, int x, int y, int z, String table, int attempts) {
        LootChest next() {
            return new LootChest(this.world, this.x, this.y, this.z, this.table, this.attempts + 1);
        }
    }

    /** 待生成的末地城。结构会跨区块,所以不能在生成器里写,要等区块加载后在世界里盖。 */
    private record EndCitySite(String world, int x, int y, int z, int attempts) {
        EndCitySite next() {
            return new EndCitySite(this.world, this.x, this.y, this.z, this.attempts + 1);
        }
    }

    private final java.util.Queue<EndCitySite> pendingEndCities =
            new java.util.concurrent.ConcurrentLinkedQueue<EndCitySite>();
    /** 结构模板缓存(结构件只有 20 个,读一次就够)。 */
    private final java.util.Map<String, moondream.nbt.StructureTemplate> templates =
            new java.util.concurrent.ConcurrentHashMap<String, moondream.nbt.StructureTemplate>();
    /** 远古城市结构件缓存。 */
    private final java.util.Map<String, moondream.nbt.StructureTemplate> ancientTemplates =
            new java.util.concurrent.ConcurrentHashMap<String, moondream.nbt.StructureTemplate>();

    /* ------------------------------------------------------------ 远古城市 */

    /** 待生成的远古城市(跨区块 + 要掏洞,等区块加载后在世界里做)。 */
    private record AncientCitySite(String world, int x, int y, int z, int attempts) {
        AncientCitySite next() {
            return new AncientCitySite(this.world, this.x, this.y, this.z, this.attempts + 1);
        }
    }

    private final java.util.Queue<AncientCitySite> pendingAncientCities =
            new java.util.concurrent.ConcurrentLinkedQueue<AncientCitySite>();
    /** 已经盖完的远古城市(x<<32|z)。 */
    private final java.util.Set<Long> builtAncientCities = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /* ------------------------------------------------------------ 平原村庄 */

    /** 待拼装的村庄。拼图结构有几十件、跨几十个区块,只能等区块加载后在真实世界里盖。 */
    private record VillageSite(String world, int x, int y, int z, int attempts) {
        VillageSite next() {
            return new VillageSite(this.world, this.x, this.y, this.z, this.attempts + 1);
        }
    }

    private final java.util.Queue<VillageSite> pendingVillages =
            new java.util.concurrent.ConcurrentLinkedQueue<VillageSite>();
    /** 已经在建的村庄(一件一件写,别一个 tick 卡死服务器)。 */
    private volatile VillageJob activeVillage;
    /** 已经盖完的村庄(x<<32|z),重启后不重复盖。 */
    private final java.util.Set<Long> builtVillages = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /**
     * 已经开始盖、但还没盖完的村庄。重启后要重来一遍 ——
     * 拼装结果是确定的(同种子同地形 → 同一座村),方块写入本身幂等,所以重盖不会有两座村。
     */
    private final java.util.Set<Long> startedVillages = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 已经盖完的末地城(x<<32|z)。 */
    private final java.util.Set<Long> builtEndCities = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 这次开机已经判定过的候选生成点(kind:x:z),免得每轮扫描都把同一个点重算一遍。 */
    private final java.util.Set<String> checkedSites = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private File structureFile;
    private volatile moondream.village.VillageBuilder villageBuilder;

    /** 一次村庄建造任务:所有结构件已经算好,分几个 tick 写下去。 */
    private static final class VillageJob {
        final String world;
        final int x;
        final int y;
        final int z;
        final List<moondream.village.VillageLayout.PieceLayout> layouts;
        int index;
        /** 开挖阶段的下标:所有件先挖完再放方块,否则后挖的会把先放的屋顶挖掉。 */
        int carveIndex;
        int carved;
        int blocks;
        int spawned;
        int entities;
        final long started = System.currentTimeMillis();

        VillageJob(String world, int x, int y, int z,
                   List<moondream.village.VillageLayout.PieceLayout> layouts) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.layouts = layouts;
            for (moondream.village.VillageLayout.PieceLayout layout : layouts) {
                this.entities += layout.entities.size();
            }
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.returnFile = new File(getDataFolder(), "return-points.yml");
        this.structureFile = new File(getDataFolder(), "structures.txt");
        loadReturnPoints();
        loadBuiltVillages();

        if (!getConfig().getBoolean("enabled", true)) {
            getLogger().info("MoonDream 在配置里关掉了(enabled: false),不建月球世界。");
            return;
        }

        World world = ensureWorld();

        getServer().getPluginManager().registerEvents(new DreamListener(this), this);
        // 区块一加载就判定是不是结构出生区块 —— 玩家飞到时结构"同一秒"开始盖,
        // 不用等 5 秒一轮的扫描。开销极小:非出生区块只是两次网格随机数。
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void onChunkLoad(org.bukkit.event.world.ChunkLoadEvent event) {
                onMoonChunkLoad(event.getWorld(), event.getChunk().getX(), event.getChunk().getZ());
            }
        }, this);
        getServer().getPluginManager().registerEvents(this.descent, this);
        this.descent.start();

        MoonCommand command = new MoonCommand(this);
        if (getCommand("moondream") != null) {
            getCommand("moondream").setExecutor(command);
            getCommand("moondream").setTabCompleter(command);
        }

        if (world != null) {
            this.voidGuard = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickVoidGuard();
                }
            }, 40L, 20L);

            // 月面基地的箱子:等区块加载后挂原版战利品表
            Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickLootChests();
                }
            }, 40L, 20L);

            // 末地城:结构跨区块,等区块加载后在世界里盖
            Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickEndCities();
                }
            }, 60L, 20L);

            // 远古城市:地下掏洞 + 放原版结构件
            Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickAncientCities();
                }
            }, 80L, 20L);

            // 老区块补建:更新插件之前就生成过的区域,靠这个把末地城/远古城市补上
            Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickSiteDiscovery();
                }
            }, 120L, 100L);

            // 原版月球群系的 ambient_particle: white_ash 0.001
            Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickAmbientParticles();
                }
            }, 60L, 10L);

            // 月球低重力(跳跃提升 + 缓降)
            Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickMoonGravity();
                }
            }, 20L, 20L);

            // 月面基地:玩家踩上着陆平台的压力板就触发
            Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickLunarPads();
                }
            }, 40L, 10L);

            // 上次没盖完的村庄:重新排队补完
            }

        if (heightMode()) {
            this.heightGuard = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
                @Override
                public void run() {
                    tickHeightGuard();
                }
            }, 40L, 10L);
            getLogger().info("高度触发已开启:主世界 y ≥ " + configuredHeight()
                    + "(玩家的 Y 不受建造上限限制,鞘翅可以一直往上飞)");
        }

        getLogger().info("MoonDream 已启用,月球世界 " + worldName()
                + ",地形引擎:" + terrainStatus());
    }

    @Override
    public void onDisable() {
        if (this.voidGuard != null) {
            this.voidGuard.cancel();
            this.voidGuard = null;
        }
        if (this.heightGuard != null) {
            this.heightGuard.cancel();
            this.heightGuard = null;
        }
        this.descent.stop();
        saveReturnPoints();
    }

    /* ------------------------------------------------------------------ 配置 */

    /** 主世界文件夹 —— 数据包只从这里读。 */
    private File mainWorldFolder() {
        final List<World> worlds = Bukkit.getWorlds();
        return worlds.isEmpty() ? new File(Bukkit.getWorldContainer(), "world")
                : worlds.get(0).getWorldFolder();
    }

    /** 诊断:三张战利品表现在能不能查到(数据包没加载时会是 false)。 */
    public boolean lootTablesAvailable() {
        return Bukkit.getLootTable(moondream.terrain.LootPack.RESUPPLY) != null
                && Bukkit.getLootTable(moondream.terrain.LootPack.LAB) != null;
    }

    /**
     * /moondream find 用:预测某区块会不会生成指定结构,会的话返回 {@code {x, y, z}}。
     * 不生成区块、不写方块。
     */
    public int[] locate(String kind, int chunkX, int chunkZ) {
        final MoonChunkGenerator gen = this.generator;
        if (gen == null) {
            return null;
        }
        final moondream.terrain.MoonTerrain terrain = gen.terrainOrNull();
        return terrain instanceof moondream.terrain.NoiseTerrain
                ? ((moondream.terrain.NoiseTerrain) terrain).locate(kind, chunkX, chunkZ) : null;
    }

    /** 当前世界名。 */

    public String worldName() {
        String name = getConfig().getString("world.name", "moon");        if (name == null || name.trim().isEmpty()) {
            return "moon";
        }
        return name.trim();
    }

    public int voidY() {
        return getConfig().getInt("world.void-y", -70);
    }

    public boolean sendMessages() {
        return getConfig().getBoolean("messages", true);
    }

    public String terrainStatus() {
        MoonChunkGenerator gen = this.generator;
        return gen == null ? "未创建世界" : gen.status();
    }

    /** 诊断:按地形引擎算该位置的密度(&gt;0 = 实心)。没初始化就返回 NaN。 */
    public double sampleDensity(int x, int y, int z) {
        MoonChunkGenerator gen = this.generator;
        return gen == null ? Double.NaN : gen.sampleDensity(x, y, z);
    }

    /* ------------------------------------------------------- 高度触发(进入方式二) */

    public boolean heightMode() {
        // 默认开:配置文件里 enter.height-mode: true;老配置没有这个键时也按开启处理
        return getConfig().getBoolean("enter.height-mode", true);
    }

    /** 配置里写的高度。玩家的 Y 不受建造上限限制,所以 700 这种值是可以真的飞到的。 */
    public int configuredHeight() {
        return getConfig().getInt("enter.height", 700);
    }

    /** 在月球里飞到多高算"脱离引力范围"(默认 600)。 */
    public int exitHeight() {
        return getConfig().getInt("exit.height", 600);
    }

    public boolean heightRequireOverworld() {
        return getConfig().getBoolean("enter.require-overworld", true);
    }

    public int rearmBelow() {
        return Math.max(0, getConfig().getInt("enter.rearm-below", 16));
    }

    private void tickHeightGuard() {
        final World moon = this.moonWorld;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (this.descent.isDescending(player)) {
                // 缓降途中本来就在高空,别把它当成"飞到了 700"再触发一次
                continue;
            }
            if (!player.hasPermission("moondream.use")) {
                continue;
            }
            World world = player.getWorld();
            if (world == null) {
                continue;
            }

            final double y = player.getLocation().getY();
            final UUID id = player.getUniqueId();
            final boolean inMoon = moon != null && world.equals(moon);

            // 在月球里飞到 exit.height(默认 600)→ 脱离月球引力,再入主世界
            if (inMoon) {
                if (y >= exitHeight()) {
                    if (sendMessages()) {
                        player.sendMessage("\u00a78\u00b7 \u00a77你脱离了月球的引力范围。");
                    }
                    leave(player, "height");
                }
                continue;
            }

            final int threshold = configuredHeight();

            if (heightRequireOverworld() && world.getEnvironment() != World.Environment.NORMAL) {
                continue;
            }

            if (y < threshold - rearmBelow()) {
                this.heightDisarmed.remove(id);
                continue;
            }
            if (y < threshold || this.heightDisarmed.contains(id)) {
                continue;
            }
            if (enter(player, true)) {
                this.heightDisarmed.add(id);
                if (sendMessages()) {
                    player.sendMessage("\u00a78\u00b7 \u00a77你在 y=" + (int) y + " 冲出了大气层。");
                }
            }
        }
    }

    /* ------------------------------------------------------------------- 世界 */

    /** 当前月球世界;没建好返回 null。 */
    public World moonWorld() {
        World cached = this.moonWorld;
        if (cached != null) {
            return cached;
        }
        return ensureWorld();
    }

    /** 建世界或加载已有世界。失败返回 null(不会抛异常出去)。 */
    public synchronized World ensureWorld() {
        World cached = this.moonWorld;
        if (cached != null) {
            return cached;
        }

        final String name = worldName();
        World loaded = Bukkit.getWorld(name);
        if (loaded != null) {
            // 名字撞了但生成器不是我们的:这个文件夹是别的插件(比如 SkyLands 里那个旧的
            // moon 近似生成器)建的。混着用会得到"旧区块 + 新区块"两种地形,所以直接拒绝,
            // 不把玩家送进去。
            if (!(loaded.getGenerator() instanceof MoonChunkGenerator)) {
                this.worldConflict = true;
                this.worldFailure = "世界 " + name + " 已存在,但生成器不是 MoonDream 的(是别的插件建的)";
                if (!this.conflictLogged) {
                    this.conflictLogged = true;
                    String generator = loaded.getGenerator() == null
                            ? "null(原版生成器)" : loaded.getGenerator().getClass().getName();
                    getLogger().severe("世界 " + name + " 已经存在,但生成器不是 MoonDream 的:" + generator);
                    getLogger().severe("这通常说明 SkyLands 的 config.yml 里还留着 worlds." + name
                            + ",而且它先建了这个世界。");
                    getLogger().severe("处理办法(任选一个):");
                    getLogger().severe("  1) 删掉 world/" + name + " 文件夹,并把 SkyLands 的 worlds."
                            + name + " 条目删掉,再重启;");
                    getLogger().severe("  2) 或者把 MoonDream 的 world.name 改成别的名字(比如 moondream),"
                            + "两个世界各用各的。");
                    getLogger().severe("在解决之前,高度触发不会把玩家送进这个世界。");
                }
                return null;
            }
            final File folder = new File(Bukkit.getWorldContainer(), name);
            if (!new File(folder, MARKER_FILE).isFile()) {
                this.worldForeign = true;
                getLogger().warning("世界 " + name + " 的文件夹里没有 MoonDream 的标记文件(" + MARKER_FILE
                        + ") —— 说明它以前被别的生成器(或旧版 MoonDream)生成过。");
                getLogger().warning("  生成器换成 MoonDream 不会重写已经存在的区块,所以旧地形/旧的水会一直留着。");
                getLogger().warning("  要干净的月球:停服 → 把 world/" + name + " 改名或删掉 → 启动。");
            }
            this.moonWorld = loaded;
            getLogger().info("月球世界已存在,直接加载:" + name);
            // 数据包只从主世界的 <level-name>/datapacks 读取,所以写在主世界文件夹里
            moondream.terrain.LootPack.install(this, mainWorldFolder());
            getLogger().warning("注意:磁盘上已有的区块不会被重新生成。如果这个文件夹以前被别的生成器"
                    + "(比如 DreamGenerator 的旧 moon 近似地形)写过,里面会留着它放过的方块"
                    + "(水、草、沙之类),MoonDream 只影响新生成的区块。");
            getLogger().warning("要一份干净的月球:停服 → 删掉 world/" + name
                    + " → 启动,让 MoonDream 重新生成。");
            return loaded;
        }

        // 先判断"这次是不是新建",再写数据包 —— 因为写数据包本身会把 world/<name>/ 目录创建出来,
        // 顺序反了就会误报成"加载旧文件夹"。
        final File worldFolder = new File(Bukkit.getWorldContainer(), name);
        final File levelDat = new File(worldFolder, "level.dat");
        final boolean freshWorld = !levelDat.isFile();
        if (freshWorld) {
            getLogger().info("world/" + name + " 没有 level.dat,这次是【新建世界】。");
        } else {
            getLogger().warning("=================== 注意 ===================");
            getLogger().warning("world/" + name + " 里已经有 level.dat,这次是【加载旧文件夹】,不是新建。");
            getLogger().warning("里面的 region 文件不会被重写 —— 旧地形/旧的水会一直留着。");
            getLogger().warning("要真正重建:先 sudo systemctl stop paper.service,");
            getLogger().warning("确认进程退出(sudo ss -lntp | grep 25565 没有输出)后再 rm -rf "
                    + worldFolder.getAbsolutePath());
            getLogger().warning("然后 ls 确认目录没了,再启动。");
            getLogger().warning("==============================================");
        }

        // 数据包只从【主世界】的 <level-name>/datapacks 读取;写到 moon/datapacks 是无效的。
        // 它必须在服务器启动时就被读到,所以写完提示重启一次。
        if (moondream.terrain.LootPack.install(this, mainWorldFolder())) {
            getLogger().warning("战利品表数据包已写入主世界:" + mainWorldFolder().getAbsolutePath());
            getLogger().warning("  数据包只在服务器启动时加载 —— 需要重启一次,箱子才会有战利品。");
        }

        MoonChunkGenerator gen = new MoonChunkGenerator(this);
        WorldCreator creator = new WorldCreator(name);
        creator.generator(gen);
        creator.environment(World.Environment.NORMAL);
        creator.type(WorldType.NORMAL);
        creator.generateStructures(false);
        String seed = getConfig().getString("world.seed", "");
        if (seed != null && !seed.trim().isEmpty()) {
            try {
                creator.seed(Long.parseLong(seed.trim()));
            } catch (NumberFormatException ex) {
                getLogger().warning("world.seed 不是数字,忽略:" + seed);
            }
        }

        World world;
        try {
            world = creator.createWorld();
        } catch (Throwable t) {
            this.worldFailure = "createWorld 抛异常:" + t;
            getLogger().log(java.util.logging.Level.SEVERE, "创建月球世界失败:" + name, t);
            return null;
        }
        if (world == null) {
            this.worldFailure = "createWorld 返回 null(看控制台)";
            getLogger().severe("创建月球世界失败(createWorld 返回 null):" + name);
            return null;
        }

        this.generator = gen;
        writeMarker(new File(Bukkit.getWorldContainer(), name), world.getSeed());
        applyWorldRules(world);
        int spawnY = buildSpawnPlatform(world);
        this.moonWorld = world;
        getLogger().info("月球世界已就绪:" + name + "(出生高度 " + spawnY + ",地形引擎:" + terrainStatus() + ")");
        return world;
    }

    private void applyWorldRules(World world) {
        world.setGameRule(GameRule.DO_PATROL_SPAWNING, Boolean.FALSE);
        world.setGameRule(GameRule.DO_TRADER_SPAWNING, Boolean.FALSE);
        world.setGameRule(GameRule.DO_INSOMNIA, Boolean.FALSE);
        world.setGameRule(GameRule.DO_MOB_SPAWNING,
                getConfig().getBoolean("world.disable-mob-spawning", false) ? Boolean.FALSE : Boolean.TRUE);

        if (getConfig().getBoolean("world.freeze-time", true)) {
            world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, Boolean.FALSE);
            world.setTime(getConfig().getLong("world.time", 6000L));
        }
        if (getConfig().getBoolean("world.disable-weather", true)) {
            world.setGameRule(GameRule.DO_WEATHER_CYCLE, Boolean.FALSE);
            world.setStorm(false);
            world.setThundering(false);
        }
        world.setKeepSpawnInMemory(false);
    }

    /** 出生平台:末地石 7x7 + 头顶清空。返回平台顶面 y。 */
    private int buildSpawnPlatform(World world) {
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();

        int y = getConfig().getInt("world.spawn-y", 0);
        if (y <= 0) {
            try {
                world.getChunkAt(0, 0).load();
            } catch (Throwable ignored) {
                // 区块加载失败也要能落地,下面用 fallback-y
            }
            // 注意不能用 getHighestBlockYAt:它会把水面算成"最高的方块",
            // 在旧区块(海平面 63 全是水)里会把出生平台直接盖在水面上。
            int highest = findSolidGroundY(world, 0, 0);
            if (highest <= minY || highest < voidY() + 1) {
                y = getConfig().getInt("world.fallback-y", 70);
            } else {
                y = highest;
            }
        }
        y = Math.max(minY + 4, Math.min(maxY - 8, y));

        int radius = Math.max(0, getConfig().getInt("world.spawn-platform-radius", 3));
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                world.getBlockAt(dx, y, dz).setType(Material.END_STONE, false);
                for (int above = 1; above <= 4; above++) {
                    if (y + above < maxY) {
                        world.getBlockAt(dx, y + above, dz).setType(Material.AIR, false);
                    }
                }
            }
        }
        world.setSpawnLocation(0, y + 1, 0);
        return y;
    }

    /**
     * 在新建的世界文件夹里写一个标记文件。
     *
     * <p>作用:以后加载这个文件夹时,如果标记不存在,就能确定"这个存档不是 MoonDream 第一次
     * 生成的"(比如是旧版近似月球留下的),旧区块里的水/草也就说得通了。</p>
     */
    private void writeMarker(File worldFolder, long seed) {
        try {
            final File marker = new File(worldFolder, MARKER_FILE);
            final File parent = marker.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            final String text = "MoonDream world marker\n"
                    + "created=" + new java.util.Date() + "\n"
                    + "seed=" + seed + "\n"
                    + "注意:删掉这个文件不影响地形,只会让插件下次以为这是别人的存档。\n";
            java.nio.file.Files.write(marker.toPath(),
                    text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            getLogger().warning("写 " + MARKER_FILE + " 失败:" + t);
        }
    }

    /**
     * 找该列最高的<b>实心</b>方块(水面、岩浆、草之类不算)。
     *
     * <p>{@code getHighestBlockYAt} 对水/雪也返回,旧区块海平面 63 全是水的时候会把出生点
     * 定在水面上,所以这里自己往下扫。找不到就返回世界底部。</p>
     */
    public int findSolidGroundY(World world, int x, int z) {
        for (int y = world.getMaxHeight() - 1; y > world.getMinHeight(); y--) {
            try {
                if (world.getBlockAt(x, y, z).getType().isSolid()) {
                    return y;
                }
            } catch (Throwable ignored) {
                return world.getMinHeight();
            }
        }
        return world.getMinHeight();
    }

    /* ------------------------------------------------------------------- 进出 */

    public boolean isInMoon(Player player) {
        return player != null && player.getWorld() != null
                && player.getWorld().getName().equals(worldName());
    }

    public Descent descent() {
        return this.descent;
    }

    /** 进近高度:在目标地面上方多少格开始下降。 */
    public int descentHeight() {
        return Math.max(16, getConfig().getInt("descent.height", 400));
    }

    /** 把玩家送进月球:先到出生平台上方 400 格,再慢慢降下来。 */
    public boolean enter(Player player, boolean remember) {
        World world = ensureWorld();
        if (world == null) {
            // 之前这里是静默失败:飞上 y=700 什么也不发生,玩家只会觉得"坏了"。
            if (sendMessages()) {
                final long now = System.currentTimeMillis();
                final Long last = this.enterFailureShown.get(player.getUniqueId());
                if (last == null || now - last > 60_000L) {
                    this.enterFailureShown.put(player.getUniqueId(), now);
                    player.sendMessage("\u00a7c[MoonDream] 月球世界没建起来:"
                            + (this.worldFailure == null ? "未知原因" : this.worldFailure));
                    player.sendMessage("\u00a78\u00b7 \u00a77用 /moondream status 看详情,具体报错在控制台。");
                }
            }
            return false;
        }
        if (remember && !isInMoon(player)) {
            rememberReturnPoint(player);
        }
        final Location spawn = world.getSpawnLocation();
        final int groundY = spawn.getBlockY() - 1;
        // 从高空被送进来的话,回来时落点可能又高于阈值,先解除武装,免得落地就再进来一次。
        this.heightDisarmed.add(player.getUniqueId());

        if (sendMessages()) {
            player.sendMessage("\u00a7b[MoonDream] \u00a7f已进入轨道,正在进近...");
        }
        this.descent.begin(player, world,
                spawn.getBlockX() + 0.5D, groundY + descentHeight(), spawn.getBlockZ() + 0.5D,
                player.getLocation().getYaw(), player.getLocation().getPitch());
        return true;
    }

    /**
     * 从月球再入主世界:显示"已脱离月球轨道,再入大气层程序执行...",然后落到原落点的地面上,同样是缓降。
     *
     * @param reason 只用于日志
     */
    public boolean leave(Player player, String reason) {
        // 离开月球就撤掉低重力的跳跃提升(缓降交给再入流程自己管)
        clearMoonGravity(player);
        ReturnPoint point = this.returnPoints.remove(player.getUniqueId());
        saveReturnPoints();

        Location back = returnLocation(point);
        if (back == null) {
            List<World> worlds = Bukkit.getWorlds();
            if (worlds.isEmpty()) {
                getLogger().warning("没有可用世界,无法送回 " + player.getName());
                return false;
            }
            back = worlds.get(0).getSpawnLocation();
        }
        final World world = back.getWorld();
        if (world == null) {
            return false;
        }
        final int groundY = findSolidGroundY(world, back.getBlockX(), back.getBlockZ());
        this.heightDisarmed.add(player.getUniqueId());

        if (sendMessages()) {
            player.sendMessage("\u00a7b[MoonDream] \u00a7f已脱离月球轨道,再入大气层程序执行...");
        }
        this.descent.begin(player, world,
                back.getBlockX() + 0.5D, groundY + descentHeight(), back.getBlockZ() + 0.5D,
                back.getYaw(), back.getPitch());
        getLogger().info(player.getName() + " 离开月球(" + reason + "),从 y="
                + (groundY + descentHeight()) + " 开始缓降回主世界。");
        return true;
    }

    /** 死亡时用的"主世界重生点":优先玩家自己的床/锚,其次主世界出生点。 */
    public Location overworldRespawn(Player player) {
        try {
            Location bed = player.getBedSpawnLocation();
            if (bed != null && bed.getWorld() != null
                    && bed.getWorld().getEnvironment() == World.Environment.NORMAL
                    && !bed.getWorld().getName().equals(worldName())) {
                return bed;
            }
        } catch (Throwable ignored) {
            // 床在别的维度之类的情况,退回主世界出生点
        }
        List<World> worlds = Bukkit.getWorlds();
        return worlds.isEmpty() ? null : worlds.get(0).getSpawnLocation();
    }

    /**
     * 把落点变成"落地安全的位置"。
     *
     * <p>高度触发是在半空中把人送走的(比如 y=700 在飞),落点也就在半空;
     * 直接传回去等于从 700 格摔下来。所以这里判断:落点在世界顶上之,或者脚下方块不是实心,
     * 就把它吸附到该列的地表。正常睡床的落点脚下是实心,不会被改。</p>
     */
    public Location returnLocation(ReturnPoint point) {
        if (point == null) {
            return null;
        }
        Location location = point.toLocation();
        if (location == null) {
            return null;
        }
        World world = location.getWorld();
        if (world == null) {
            return null;
        }
        final int x = location.getBlockX();
        final int z = location.getBlockZ();
        final int y = location.getBlockY();
        final int maxBlock = world.getMaxHeight() - 1;

        boolean needsGround = y > maxBlock;
        if (!needsGround) {
            try {
                needsGround = world.getBlockAt(x, Math.max(world.getMinHeight(), y - 1), z).getType().isAir();
            } catch (Throwable ignored) {
                needsGround = false;
            }
        }
        if (needsGround) {
            int highest = findSolidGroundY(world, x, z);
            int safeY = Math.max(world.getMinHeight() + 1, Math.min(highest + 1, maxBlock));
            location.setY(safeY);
        }
        return location;
    }

    public ReturnPoint returnPoint(Player player) {
        return this.returnPoints.get(player.getUniqueId());
    }

    /** 取出并删除落点(重生事件里用,避免下次再吃到同一个点)。 */
    public ReturnPoint consumeReturnPoint(Player player) {
        ReturnPoint point = this.returnPoints.remove(player.getUniqueId());
        if (point != null) {
            saveReturnPoints();
        }
        return point;
    }

    public void rememberReturnPoint(Player player) {
        Location loc = player.getLocation();
        if (loc.getWorld() == null) {
            return;
        }
        this.returnPoints.put(player.getUniqueId(), new ReturnPoint(
                loc.getWorld().getName(),
                loc.getX(), loc.getY(), loc.getZ(),
                loc.getYaw(), loc.getPitch()));
        saveReturnPoints();
    }

    /* -------------------------------------------------------------- 虚空保护 */

    private void tickVoidGuard() {
        World world = this.moonWorld;
        if (world == null) {
            return;
        }
        if (getConfig().getBoolean("world.disable-weather", true) && world.hasStorm()) {
            world.setStorm(false);
        }

        if (!getConfig().getBoolean("return.on-void", true)) {
            return;
        }
        final int voidY = voidY();
        for (Player player : world.getPlayers()) {
            if (player.getLocation().getY() < voidY) {
                // leave() 自己会发"已脱离月球轨道,再入大气层程序执行..."
                leave(player, "void");
            }
        }
    }

    /* ------------------------------------------------------------------ 落盘 */

    private void loadReturnPoints() {
        this.returnPoints.clear();
        if (this.returnFile == null || !this.returnFile.isFile()) {
            return;
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(this.returnFile);
        for (String key : yml.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            ConfigurationSection section = yml.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            String world = section.getString("world", "");
            if (world == null || world.isEmpty()) {
                continue;
            }
            this.returnPoints.put(uuid, new ReturnPoint(
                    world,
                    section.getDouble("x"),
                    section.getDouble("y"),
                    section.getDouble("z"),
                    (float) section.getDouble("yaw"),
                    (float) section.getDouble("pitch")));
        }
        getLogger().info("已载入 " + this.returnPoints.size() + " 个进月球前的落点。");
    }

    private void saveReturnPoints() {
        if (this.returnFile == null) {
            return;
        }
        YamlConfiguration yml = new YamlConfiguration();
        for (Map.Entry<UUID, ReturnPoint> entry : this.returnPoints.entrySet()) {
            ReturnPoint point = entry.getValue();
            String base = entry.getKey().toString() + ".";
            yml.set(base + "world", point.world);
            yml.set(base + "x", point.x);
            yml.set(base + "y", point.y);
            yml.set(base + "z", point.z);
            yml.set(base + "yaw", (double) point.yaw);
            yml.set(base + "pitch", (double) point.pitch);
        }
        try {
            if (!this.returnFile.getParentFile().isDirectory() && !this.returnFile.getParentFile().mkdirs()) {
                getLogger().warning("建不了目录:" + this.returnFile.getParentFile());
                return;
            }
            yml.save(this.returnFile);
        } catch (IOException ex) {
            getLogger().log(java.util.logging.Level.WARNING, "保存 return-points.yml 失败", ex);
        }
    }

    /* ------------------------------------------------------------ 白色灰烬 */

    /**
     * 原版月球群系的 {@code ambient_particle: white_ash, 0.001} —— 空气里一直飘着白灰。
     *
     * <p>群系粒子是客户端按群系画的,插件改不到,所以用服务端给玩家补粒子来近似:
     * 每 0.5 秒在玩家周围 20x12x20 的盒子里撒 {@code ambient-particles-per-cycle} 个。</p>
     */
    private void tickAmbientParticles() {
        if (!getConfig().getBoolean("ambient-particles", true)) {
            return;
        }
        final World world = this.moonWorld;
        if (world == null || world.getPlayers().isEmpty()) {
            return;
        }
        final int count = Math.max(0, Math.min(20,
                getConfig().getInt("ambient-particles-per-cycle", 3)));
        if (count == 0) {
            return;
        }
        for (Player player : world.getPlayers()) {
            try {
                player.spawnParticle(org.bukkit.Particle.WHITE_ASH,
                        player.getLocation().add(0.0D, 2.0D, 0.0D), count,
                        10.0D, 6.0D, 10.0D, 0.0D);
            } catch (Throwable ignored) {
                // 粒子发送失败不能影响别的
            }
        }
    }

    /* ------------------------------------------------------------ 战利品箱 */

    /** 生成器发现一个需要挂战利品表的箱子时调用(可能在异步线程)。 */
    public void queueLootChest(String world, int x, int y, int z, boolean lab) {
        queueLootChest(world, x, y, z, lab ? "moon_lab" : "moon_resuply");
    }

    /** 同上,直接指定表名({@code moon_lab} / {@code moon_resuply} / {@code end_city_treasure})。 */
    public void queueLootChest(String world, int x, int y, int z, String table) {
        if (this.pendingChests.size() > 4096) {
            return;
        }
        this.pendingChests.add(new LootChest(world, x, y, z, table, 0));
    }

    /** 生成器决定在某处放一座末地城(区块加载后由 {@link #tickEndCities()} 盖出来)。 */
    public void queueEndCity(String world, int x, int y, int z) {
        if (this.builtEndCities.contains(villageKey(x, z))) {
            return;
        }
        if (this.pendingEndCities.size() > 4096) {
            return;
        }
        for (EndCitySite pending : this.pendingEndCities) {
            if (pending.x == x && pending.z == z) {
                return;
            }
        }
        this.pendingEndCities.add(new EndCitySite(world, x, y, z, 0));
    }

    /** 生成器决定在某处放一座远古城市(区块加载后由 {@link #tickAncientCities()} 掏洞 + 盖)。 */
    public void queueAncientCity(String world, int x, int y, int z) {
        if (this.builtAncientCities.contains(villageKey(x, z))) {
            return;
        }
        if (this.pendingAncientCities.size() > 512) {
            return;
        }
        for (AncientCitySite pending : this.pendingAncientCities) {
            if (pending.x == x && pending.z == z) {
                return;
            }
        }
        this.pendingAncientCities.add(new AncientCitySite(world, x, y, z, 0));
    }

    /** 已经盖完的远古城市数(给 status 看)。 */
    public int builtAncientCityCount() {
        return this.builtAncientCities.size();
    }

    /** 正在排队的远古城市数(给 status 看)。 */
    public int pendingAncientCityCount() {
        return this.pendingAncientCities.size();
    }

    /** 生成器决定在某处盖一座平原村庄(区块加载后由 {@link #tickVillages()} 拼出来)。 */
    public void queueVillage(String world, int x, int y, int z) {
        if (this.pendingVillages.size() > 64) {
            return;
        }
        if (this.builtVillages.contains(villageKey(x, z))) {
            return;
        }
        // 队列很短,线性查重就够了;免得同一座村子排队两次
        for (VillageSite pending : this.pendingVillages) {
            if (pending.x == x && pending.z == z) {
                return;
            }
        }
        this.pendingVillages.add(new VillageSite(world, x, y, z, 0));
    }

    /** 正在盖的村庄数(给 /moondream status 看)。 */
    public int pendingVillageCount() {
        return this.pendingVillages.size() + (this.activeVillage == null ? 0 : 1);
    }

    /** 已经盖完的村庄数。 */
    public int builtVillageCount() {
        return this.builtVillages.size();
    }

    /**
     * 给待处理的箱子挂上原版战利品表:
     * {@code MOON_RESUPLY → moondream:chests/moon_resuply},{@code MOON_LAB → moondream:chests/moon_lab}。
     *
     * <p>表来自 {@code VanillaChestLoot.java} 导出的数据包({@link moondream.terrain.LootPack}),
     * 所以箱子内容是<b>原版那张表</b>,并且是打开时才掷的。</p>
     */
    private void tickLootChests() {
        final World world = this.moonWorld;
        if (world == null || this.pendingChests.isEmpty()) {
            return;
        }
        int budget = 64;
        final int size = this.pendingChests.size();

        for (int i = 0; i < size && budget > 0; i++) {
            final LootChest pending = this.pendingChests.poll();
            if (pending == null) {
                return;
            }
            if (!world.getName().equals(pending.world)) {
                continue;
            }
            if (!world.isChunkLoaded(pending.x >> 4, pending.z >> 4)) {
                requeue(pending);
                continue;
            }
            budget--;

            final org.bukkit.block.Block block = world.getBlockAt(pending.x, pending.y, pending.z);
            if (block.getType() != Material.CHEST) {
                continue;
            }
            // 表名可能带命名空间(村庄/末地城用的是 minecraft:chests/...),
            // 不带的话按老规矩当 moondream 自己的表(chests/moon_lab 之类)。
            final org.bukkit.NamespacedKey key = pending.table.indexOf(':') >= 0
                    ? org.bukkit.NamespacedKey.fromString(pending.table)
                    : new org.bukkit.NamespacedKey(
                            moondream.terrain.LootPack.NAMESPACE, "chests/" + pending.table);
            final org.bukkit.loot.LootTable table = key == null ? null : Bukkit.getLootTable(key);
            if (table == null) {
                if (!this.lootTableMissingLogged) {
                    this.lootTableMissingLogged = true;
                    getLogger().warning("找不到战利品表 " + key
                            + " —— 数据包在主世界文件夹的 datapacks/"
                            + moondream.terrain.LootPack.PACK_NAME
                            + " 里,而数据包只在服务器启动时加载:重启一次即可,箱子会先空着。");
                }
                requeue(pending);
                continue;
            }

            try {
                final org.bukkit.block.Chest chest = (org.bukkit.block.Chest) block.getState();
                chest.getBlockInventory().clear();
                chest.setLootTable(table);
                chest.setSeed(world.getSeed()
                        ^ ((long) pending.x * 31L) ^ ((long) pending.z * 17L) ^ pending.y);
                chest.update(true, false);
            } catch (Throwable t) {
                getLogger().log(java.util.logging.Level.WARNING,
                        "给箱子 " + pending.x + "," + pending.y + "," + pending.z + " 挂战利品表失败", t);
            }
        }
    }

    private void requeue(LootChest pending) {
        if (pending.attempts < 600) {   // 约 10 分钟;区块一直不加载就放弃
            this.pendingChests.add(pending.next());
        }
    }

    /* ------------------------------------------------------------ 末地城 */

    /** 读一个原版末地城结构件(生成阶段的"结构盖章"也要用,所以是 public)。 */
    public moondream.nbt.StructureTemplate structureTemplate(String name) {
        return template(name);
    }

    /** 结构是否在区块生成时就直接写进 ChunkData(默认开)。 */
    public boolean stampAtGeneration() {
        return getConfig().getBoolean("village.stamp-at-generation", true);
    }

    /** 读一个原版结构件(缓存在 {@link #templates} 里,失败返回 null)。 */
    private moondream.nbt.StructureTemplate template(String name) {
        final moondream.nbt.StructureTemplate cached = this.templates.get(name);
        if (cached != null) {
            return cached;
        }
        try (java.io.InputStream in = getResource("end_city/" + name + ".nbt")) {
            if (in == null) {
                getLogger().warning("插件里没有结构件:end_city/" + name + ".nbt");
                return null;
            }
            final moondream.nbt.StructureTemplate template = moondream.nbt.StructureTemplate.load(in);
            this.templates.put(name, template);
            return template;
        } catch (Throwable t) {
            getLogger().log(java.util.logging.Level.WARNING, "读取结构件失败:" + name, t);
            return null;
        }
    }

    private void requeueSite(EndCitySite site) {
        if (site.attempts < 600) {
            this.pendingEndCities.add(site.next());
        }
    }

    /** 处理待生成的末地城:区块加载好了就在真实世界里盖(结构会跨区块)。 */
    /* ------------------------------------------------------------ 月球低重力 */

    /**
     * 月球低重力:Minecraft 没有"改重力"的 API,所以用两个原版效果组合模拟 ——
     * <ul>
     *   <li>{@code JUMP} 放大跳跃高度(默认 2 级,大约跳到 2.5 倍高)</li>
     *   <li>{@code SLOW_FALLING} 让下落变慢,并且<b>完全免疫摔落伤害</b></li>
     * </ul>
     * 每 20 tick 续一次 60 tick 的效果:离开月球后最多 3 秒自动消失。
     */
    private void tickMoonGravity() {
        if (!getConfig().getBoolean("gravity.moon.enabled", true)) {
            return;
        }
        final World world = this.moonWorld;
        if (world == null || world.getPlayers().isEmpty()) {
            return;
        }
        final int jump = Math.max(0, Math.min(4, getConfig().getInt("gravity.moon.jump-boost", 2)));
        final boolean slowFall = getConfig().getBoolean("gravity.moon.slow-falling", true);
        for (Player player : world.getPlayers()) {
            try {
                if (jump > 0) {
                    player.addPotionEffect(new org.bukkit.potion.PotionEffect(
                            org.bukkit.potion.PotionEffectType.JUMP, 60, jump - 1, true, false, false));
                }
                if (slowFall) {
                    player.addPotionEffect(new org.bukkit.potion.PotionEffect(
                            org.bukkit.potion.PotionEffectType.SLOW_FALLING, 60, 0, true, false, false));
                }
            } catch (Throwable ignored) {
                // 效果加不上不能影响别的
            }
        }
    }

    /** 回主世界时把低重力的两个效果清掉(缓降可能正被再入过程用到,所以只清跳跃)。 */
    public void clearMoonGravity(Player player) {
        if (player == null) {
            return;
        }
        try {
            player.removePotionEffect(org.bukkit.potion.PotionEffectType.JUMP);
        } catch (Throwable ignored) {
            // 忽略
        }
    }

    /* ------------------------------------------------------------ 月面基地(玩家触发) */

    /**
     * 原版 {@code lunar_base} 的触发方式:玩家踩上"轻质测重压力板",下面那个"lunar 漏斗"
     * 就会变成岩浆,然后着陆器从天而降、铜结构慢慢长出来。
     *
     * <p>这里每 10 tick 检查一次月球里的玩家:脚下是轻质测重压力板、下面一格是漏斗,
     * 就认定踩到了着陆平台。</p>
     */
    private void tickLunarPads() {
        final World world = this.moonWorld;
        if (world == null || world.getPlayers().isEmpty()) {
            return;
        }
        for (Player player : world.getPlayers()) {
            final org.bukkit.block.Block feet = player.getLocation().getBlock();
            if (feet.getType() != Material.LIGHT_WEIGHTED_PRESSURE_PLATE) {
                continue;
            }
            final org.bukkit.block.Block below = feet.getRelative(0, -1, 0);
            if (below.getType() != Material.DROPPER) {
                continue;
            }
            triggerLunarPad(world, below.getX(), below.getY(), below.getZ());
        }
    }

    /** 踩下压力板:漏斗变岩浆 + 着陆器落地 + 延迟后开始长树。 */
    private void triggerLunarPad(World world, int x, int y, int z) {
        // 漏斗 → 岩浆(原版就是这句 setBlock(LAVA))
        world.getBlockAt(x, y, z).setType(Material.LAVA, false);
        try {
            world.playSound(new org.bukkit.Location(world, x + 0.5D, y + 1.0D, z + 0.5D),
                    org.bukkit.Sound.BLOCK_BASALT_BREAK, 1.0F, 0.8F);
        } catch (Throwable ignored) {
            // 声音失败不影响流程
        }

        // 着陆器从天而降:在 +50 处生成几个下落方块
        for (int i = 0; i < 5; i++) {
            final org.bukkit.block.Block spawnAt = world.getBlockAt(x, y + 50, z);
            try {
                final org.bukkit.entity.FallingBlock falling = world.spawnFallingBlock(
                        spawnAt.getLocation().add(0.5D, 0.0D, 0.5D),
                        Material.RAW_COPPER_BLOCK.createBlockData());
                falling.setDropItem(false);
                falling.setHurtEntities(false);
            } catch (Throwable ignored) {
                // 生成失败就跳过
            }
        }

        final long delay = Math.max(20L, getConfig().getInt("lunar-base.landing-delay-ticks", 200));
        final int perTick = Math.max(1, getConfig().getInt("lunar-base.blocks-per-tick", 8));
        Bukkit.getScheduler().runTaskLater(this, new Runnable() {
            @Override
            public void run() {
                startLunarGrowth(world, x, y, z, perTick);
            }
        }, delay);
    }

    /** 把着陆器 + 铜树按 y 从低到高、每 tick 放几块地"长"出来。 */
    private void startLunarGrowth(World world, int x, int y, int z, int perTick) {
        Material leaves = Material.OXIDIZED_COPPER;
        try {
            final Material configured = Material.matchMaterial(
                    getConfig().getString("terrain.copper-tree-leaves", "OXIDIZED_COPPER"));
            if (configured != null) {
                leaves = configured;
            }
        } catch (Throwable ignored) {
            // 用默认值
        }
        final java.util.List<moondream.terrain.LunarRitual.Step> steps =
                new java.util.ArrayList<moondream.terrain.LunarRitual.Step>(
                        moondream.terrain.LunarRitual.plan(world, x, y + 1, z,
                                world.getSeed() ^ ((long) x * 341873128712L) ^ ((long) z * 132897987541L),
                                leaves, world.getMinHeight(), world.getMaxHeight()));
        if (steps.isEmpty()) {
            return;
        }
        // 从下往上长
        steps.sort(new java.util.Comparator<moondream.terrain.LunarRitual.Step>() {
            @Override
            public int compare(moondream.terrain.LunarRitual.Step a, moondream.terrain.LunarRitual.Step b) {
                return Integer.compare(a.y, b.y);
            }
        });

        getLogger().info("月面基地开始建造:" + x + "," + y + "," + z + "," + steps.size() + " 块。");
        new org.bukkit.scheduler.BukkitRunnable() {
            private int index;

            @Override
            public void run() {
                int placed = 0;
                while (this.index < steps.size() && placed < perTick) {
                    final moondream.terrain.LunarRitual.Step step = steps.get(this.index++);
                    if (step.y <= world.getMinHeight() || step.y >= world.getMaxHeight()) {
                        continue;
                    }
                    try {
                        final org.bukkit.block.Block block = world.getBlockAt(step.x, step.y, step.z);
                        if (step.table != null) {
                            block.setType(Material.CHEST, false);
                            queueLootChest(world.getName(), step.x, step.y, step.z, step.table);
                        } else if (step.data != null) {
                            block.setBlockData(step.data, false);
                        } else {
                            block.setType(step.material, false);
                        }
                    } catch (Throwable ignored) {
                        // 单个方块失败不影响整体
                    }
                    placed++;
                }
                if (this.index >= steps.size()) {
                    getLogger().info("月面基地建造完成:" + x + "," + y + "," + z + "。");
                    cancel();
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    /* ------------------------------------------------------------ 平原村庄 */

    /** 村庄拼装器(生成阶段的"结构盖章"也要用它,所以是 public)。 */
    public moondream.village.VillageBuilder villageBuilder() {        moondream.village.VillageBuilder builder = this.villageBuilder;
        if (builder != null) {
            return builder;
        }
        synchronized (this) {
            if (this.villageBuilder == null) {
                try {
                    this.villageBuilder = new moondream.village.VillageBuilder(this);
                } catch (Throwable t) {
                    getLogger().log(java.util.logging.Level.SEVERE, "初始化村庄构造器失败,村庄不会生成:", t);
                    return null;
                }
            }
            return this.villageBuilder;
        }
    }

    /**
     * 村庄建造:一个 tick 写 {@code village.pieces-per-tick} 件,全部写完再刷村民/铁傀儡。
     *
     * <p>为什么不一口气写完:一座村庄几十件、上万个方块,一次写完会卡住主线程一秒以上,
     * 玩家在旁边就能感觉到掉帧。</p>
     */
    /**
     * 给 {@code /moondream find} 用:找到的结构立刻排进建造队列。
     * 玩家照着坐标传送过去时,结构就已经在那了(而不是"报了个空坐标")。
     */
    public void ensureSite(String kind, int x, int y, int z) {
        final World world = this.moonWorld;
        if (world == null) {
            return;
        }
        if ("ancientcity".equals(kind)) {
            queueAncientCity(world.getName(), x, y, z);
        } else if ("endcity".equals(kind)) {
            queueEndCity(world.getName(), x, y, z);
        }
    }

    /**
     * 老区块补建:村庄/末地城以前只在"区块第一次生成"时登记,
     * 所以更新插件之前就已经生成的区域<b>永远不会</b>有结构 —— 而 {@code /moondream find}
     * 是按种子算的,照样会报出坐标,玩家传送过去只能看到空地。
     *
     * <p>这里反过来做:按玩家位置枚举附近的网格出生点,只要该区块<b>已经生成过</b>
     * (交给生成阶段的那些新块不用管)、判定通过、又没盖过,就排进建造队列。
     * 判定用的是生成阶段同一个函数,所以不会再出现"说有却没有"。</p>
     */
    /**
     * 某个区块加载时立刻判定:它是不是末地城/远古城市的出生区块。
     *
     * <p>是的话直接入队,下一次 tick 任务(≤1 秒)就开始盖 —— 这是"飞过去马上生成"的快路径。
     * 不是出生区块时只做两次网格哈希,几乎零开销,所以挂在每个区块加载上没有性能问题。</p>
     */
    private void onMoonChunkLoad(World world, int chunkX, int chunkZ) {
        if (world == null || !world.getName().equals(worldName())) {
            return;
        }
        final moondream.terrain.NoiseTerrain noise = noiseTerrain();
        if (noise == null) {
            return;
        }
        final String[] kinds = {"endcity"};
        for (String kind : kinds) {
            final int[] site;
            try {
                site = noise.locate(kind, chunkX, chunkZ);
            } catch (Throwable t) {
                return;   // 判定出错就放弃这一次,交给 5 秒扫描兜底
            }
            if (site == null) {
                continue;
            }
            final long key = villageKey(site[0], site[2]);
            if ("endcity".equals(kind)) {
                if (!this.builtEndCities.contains(key)) {
                    queueEndCity(world.getName(), site[0], site[1], site[2]);
                    getLogger().info("区块 " + chunkX + "," + chunkZ
                            + " 加载时发现末地城出生点,立刻排队建造。");
                }
            } else {
                if (!this.builtAncientCities.contains(key)) {
                    queueAncientCity(world.getName(), site[0], site[1], site[2]);
                    getLogger().info("区块 " + chunkX + "," + chunkZ
                            + " 加载时发现远古城市出生点,立刻排队建造。");
                }
            }
        }
    }

    private void tickSiteDiscovery() {
        final World world = this.moonWorld;
        if (world == null || !getConfig().getBoolean("structures.retro-build", true)) {
            return;
        }
        final MoonChunkGenerator gen = this.generator;
        final moondream.terrain.MoonTerrain terrain = gen == null ? null : gen.terrainOrNull();
        if (!(terrain instanceof moondream.terrain.NoiseTerrain)) {
            return;
        }
        final moondream.terrain.NoiseTerrain noise = (moondream.terrain.NoiseTerrain) terrain;
        final java.util.List<Player> players = world.getPlayers();
        if (players.isEmpty()) {
            return;
        }
        if (this.checkedSites.size() > 200000) {
            this.checkedSites.clear();
        }
        final String[] kinds = {"endcity"};
        int budget = 8;   // 每轮最多判定几个候选:判定要扫地形,别在主线程上堆
        for (Player player : players) {
            if (budget <= 0) {
                return;
            }
            final int chunkX = player.getLocation().getBlockX() >> 4;
            final int chunkZ = player.getLocation().getBlockZ() >> 4;
            for (String kind : kinds) {
                if (budget <= 0) {
                    return;
                }
                for (int[] cell : noise.candidateSites(kind, chunkX, chunkZ, 10)) {
                    if (budget <= 0) {
                        return;
                    }
                    final String id = kind + ':' + cell[0] + ':' + cell[1];
                    if (!this.checkedSites.add(id)) {
                        continue;   // 这次开机已经判定过
                    }
                    // 还没生成的区块交给生成阶段登记,这里只管"已经生成但当年没结构"的
                    if (!world.isChunkGenerated(cell[0], cell[1])) {
                        continue;
                    }
                    budget--;
                    final int[] site = noise.locate(kind, cell[0], cell[1]);
                    if (site == null) {
                        continue;
                    }
                    final long key = villageKey(site[0], site[2]);
                    if ("ancientcity".equals(kind)) {
                        if (this.builtAncientCities.contains(key)) {
                            continue;
                        }
                        queueAncientCity(world.getName(), site[0], site[1], site[2]);
                        getLogger().info("补建远古城市:区块 " + cell[0] + "," + cell[1]
                                + " 早就生成过,排队掏洞盖出来。");
                    } else {
                        if (this.builtEndCities.contains(key)) {
                            continue;
                        }
                        queueEndCity(world.getName(), site[0], site[1], site[2]);
                        getLogger().info("补建末地城:区块 " + cell[0] + "," + cell[1] + " 早就生成过,排队盖出来。");
                    }
                }
            }
        }
    }

    private void tickVillages() {
        final World world = this.moonWorld;
        if (world == null) {
            return;
        }
        VillageJob job = this.activeVillage;
        if (job == null) {
            if (this.pendingVillages.isEmpty()) {
                return;
            }
            final VillageSite site = this.pendingVillages.poll();
            if (site == null) {
                return;
            }
            if (!world.getName().equals(site.world)) {
                return;
            }
            if (!world.isChunkLoaded(site.x >> 4, site.z >> 4)) {
                requeueVillage(site);
                return;
            }
            if (this.builtVillages.contains(villageKey(site.x, site.z))) {
                return;
            }
            job = startVillage(world, site);
            if (job == null) {
                return;
            }
            this.activeVillage = job;
        }
        continueVillage(world, job);
    }

    /** 拼装(纯计算,不写世界):决定这座村庄有哪些结构件、各自在哪、转多少度。 */
    private VillageJob startVillage(World world, VillageSite site) {
        final moondream.village.VillageBuilder builder = villageBuilder();
        if (builder == null) {
            return null;
        }
        final long seed = world.getSeed() ^ ((long) site.x * 341873128712L)
                ^ ((long) site.z * 132897987541L) ^ 0x56494C4C41474531L;

        // 高度源:直接问地形引擎(原版 getFirstFreeHeight 走的也是噪声地形,不加载区块),
        // 这样拼装阶段一块区块都不用加载,不会卡主线程。
        final java.util.Map<Long, Integer> heightCache = new java.util.HashMap<Long, Integer>();
        final moondream.village.VillageLayout.Heights heights = new moondream.village.VillageLayout.Heights() {
            @Override
            public int firstFreeHeight(int x, int z) {
                final long key = ((long) x << 32) ^ (z & 0xFFFFFFFFL);
                final Integer cached = heightCache.get(key);
                if (cached != null) {
                    return cached.intValue();
                }
                final int height = columnTop(world, x, z);
                heightCache.put(key, Integer.valueOf(height));
                return height;
            }
        };

        final long started = System.nanoTime();
        final java.util.List<moondream.village.VillageAssembly.Piece> pieces =
                builder.plan(seed, site.x, site.z, heights);
        if (pieces.isEmpty()) {
            getLogger().warning("村庄拼装结果是空的(起点 " + site.x + "," + site.z + "),跳过。");
            return null;
        }
        final java.util.List<moondream.village.VillageLayout.PieceLayout> layouts =
                new java.util.ArrayList<moondream.village.VillageLayout.PieceLayout>(pieces.size());
        int entities = 0;
        for (moondream.village.VillageAssembly.Piece piece : pieces) {
            final moondream.village.VillageLayout.PieceLayout layout = builder.layout(piece, heights);
            layouts.add(layout);
            entities += layout.entities.size();
        }
        final long millis = (System.nanoTime() - started) / 1000000L;
        getLogger().info("村庄拼装完成:" + pieces.size() + " 件 / " + entities + " 个实体,起点 "
                + site.x + "," + site.y + "," + site.z + ",用时 " + millis + "ms。");
        // 记下"开工了":万一服务器在盖到一半时重启,下次进来会把这座村重盖一遍(结果完全一样)
        this.startedVillages.add(villageKey(site.x, site.z));
        saveBuiltVillages();
        return new VillageJob(world.getName(), site.x, site.y, site.z, layouts);
    }

    /** 继续写方块;写完了就刷实体并落盘。 */
    private void continueVillage(World world, VillageJob job) {
        final moondream.village.VillageBuilder builder = villageBuilder();
        if (builder == null) {
            this.activeVillage = null;
            return;
        }
        final int perTick = Math.max(1, Math.min(16, getConfig().getInt("village.pieces-per-tick", 3)));
        int done = 0;
        // 第一遍:把所有件占位范围内的地形挖空。必须整座村挖完再放方块,
        // 否则后挖的件会把先放好的屋顶挖掉(房子埋在山坡里的根因)。
        while (job.carveIndex < job.layouts.size() && done < perTick) {
            final moondream.village.VillageLayout.PieceLayout layout = job.layouts.get(job.carveIndex++);
            try {
                job.carved += builder.carvePiece(world, layout);
            } catch (Throwable t) {
                getLogger().log(java.util.logging.Level.WARNING, "挖村庄结构件空间失败:" + layout, t);
            }
            done++;
        }
        if (job.carveIndex < job.layouts.size()) {
            return;
        }
        while (job.index < job.layouts.size() && done < perTick) {
            final moondream.village.VillageLayout.PieceLayout layout = job.layouts.get(job.index++);
            try {
                job.blocks += builder.placeBlocks(world, layout);
            } catch (Throwable t) {
                getLogger().log(java.util.logging.Level.WARNING, "写村庄结构件失败:" + layout, t);
            }
            done++;
        }
        if (job.index < job.layouts.size()) {
            return;
        }

        // 地板全部铺好之后再刷实体:先刷会掉进还没铺好的坑里
        if (getConfig().getBoolean("village.entities", true)) {
            for (moondream.village.VillageLayout.PieceLayout layout : job.layouts) {
                try {
                    job.spawned += builder.spawnEntities(world, layout);
                } catch (Throwable t) {
                    getLogger().log(java.util.logging.Level.WARNING, "刷村庄实体失败", t);
                }
            }
        }
        this.builtVillages.add(villageKey(job.x, job.z));
        saveBuiltVillages();
        getLogger().info("村庄建造完成:" + job.layouts.size() + " 件 / " + job.blocks + " 个方块 / 挖开 "
                + job.carved + " 格 / 实体 "
                + job.spawned + "/" + job.entities + ",起点 " + job.x + "," + job.y + "," + job.z
                + ",总用时 " + (System.currentTimeMillis() - job.started) + "ms。");
        this.activeVillage = null;
    }

    private void requeueVillage(VillageSite site) {
        if (site.attempts < 600) {   // 约 10 分钟;区块一直不加载就放弃
            this.pendingVillages.add(site.next());
        }
    }

    /** 启动时把"上次盖到一半"的村庄重新排进队列。 */
    private void resumeVillages(World world) {
        if (this.startedVillages.isEmpty() || !getConfig().getBoolean("village.enabled", true)) {
            return;
        }
        int count = 0;
        for (Long key : this.startedVillages) {
            if (this.builtVillages.contains(key)) {
                continue;
            }
            final int x = (int) (key.longValue() >> 32);
            final int z = (int) (key.longValue() & 0xFFFFFFFFL);
            this.pendingVillages.add(new VillageSite(world.getName(), x, 0, z, 0));
            count++;
        }
        if (count > 0) {
            getLogger().info("有 " + count + " 座村庄上次没盖完,重新排队补完(拼装结果确定,和原来完全一样)。");
        }
    }

    /** 当前的地形引擎(必须是噪声地形,否则结构相关功能全关)。 */
    private moondream.terrain.NoiseTerrain noiseTerrain() {
        final MoonChunkGenerator gen = this.generator;
        final moondream.terrain.MoonTerrain terrain = gen == null ? null : gen.terrainOrNull();
        return terrain instanceof moondream.terrain.NoiseTerrain
                ? (moondream.terrain.NoiseTerrain) terrain : null;
    }

    /** 该列"地表 + 1":优先问地形引擎,拿不到就用世界高度图。 */
    private int columnTop(World world, int x, int z) {
        final MoonChunkGenerator gen = this.generator;
        final moondream.terrain.MoonTerrain terrain = gen == null ? null : gen.terrainOrNull();
        if (terrain instanceof moondream.terrain.NoiseTerrain) {
            return ((moondream.terrain.NoiseTerrain) terrain).firstFreeHeight(x, z);
        }
        return world.getHighestBlockYAt(x, z) + 1;
    }

    private static long villageKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private void loadBuiltVillages() {
        this.builtVillages.clear();
        this.startedVillages.clear();
        boolean versionOk = false;   // 文件里的版本戳和当前构建一致才认旧记录
        // 旧版本叫 villages.txt(村庄时代的遗留名),这里做一次迁移:新文件不存在就用旧文件
        File source = this.structureFile;
        if (source == null || !source.isFile()) {
            final File legacy = new File(getDataFolder(), "villages.txt");
            if (legacy.isFile()) {
                source = legacy;
                getLogger().info("发现旧的 villages.txt,迁移到 structures.txt。");
            }
        }
        if (source == null || !source.isFile()) {
            return;
        }
        try {
            for (String line : java.nio.file.Files.readAllLines(source.toPath(),
                    java.nio.charset.StandardCharsets.UTF_8)) {
                final String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                if (trimmed.startsWith("# version ")) {
                    versionOk = trimmed.endsWith(BUILD_TAG);
                    continue;
                }
                final String[] parts = trimmed.split("\\s+");
                int at = 0;
                boolean endCity = false;
                boolean ancientCity = false;
                if ("endcity".equals(parts[0])) {
                    endCity = true;
                    at = 1;
                } else if ("ancientcity".equals(parts[0])) {
                    ancientCity = true;
                    at = 1;
                }
                if (parts.length - at < 2) {
                    continue;
                }
                try {
                    final long key = villageKey(Integer.parseInt(parts[at]), Integer.parseInt(parts[at + 1]));
                    final String state = parts.length > at + 2 ? parts[at + 2] : "done";
                    if (endCity) {
                        // 版本变了(插件更新过)就作废旧记录,让这座城按新逻辑重建
                        if (versionOk && "done".equals(state)) {
                            this.builtEndCities.add(key);
                        }
                    } else if (ancientCity) {
                        if (versionOk && "done".equals(state)) {
                            this.builtAncientCities.add(key);
                        }
                    } else if ("building".equals(state)) {
                        this.startedVillages.add(key);
                    } else {
                        this.builtVillages.add(key);
                    }
                } catch (NumberFormatException ignored) {
                    // 坏行跳过
                }
            }
        } catch (Exception ex) {
            getLogger().warning("读 structures.txt 失败(会当成一个结构都没盖过):" + ex);
        }
    }

    private void saveBuiltVillages() {
        if (this.structureFile == null) {
            return;
        }
        try {
            final File parent = this.structureFile.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                parent.mkdirs();
            }
            final StringBuilder builder = new StringBuilder(
                    "# version " + BUILD_TAG + "\n"
                    + "# [endcity|ancientcity] x z done —— 已经盖完的结构(重启不重复盖)\n");
            for (Long key : this.builtVillages) {
                builder.append((int) (key.longValue() >> 32)).append(' ')
                        .append((int) (key.longValue() & 0xFFFFFFFFL)).append(" done\n");
            }
            for (Long key : this.startedVillages) {
                if (this.builtVillages.contains(key)) {
                    continue;
                }
                builder.append((int) (key.longValue() >> 32)).append(' ')
                        .append((int) (key.longValue() & 0xFFFFFFFFL)).append(" building\n");
            }
            for (Long key : this.builtEndCities) {
                builder.append("endcity ")
                        .append((int) (key.longValue() >> 32)).append(' ')
                        .append((int) (key.longValue() & 0xFFFFFFFFL)).append(" done\n");
            }
            for (Long key : this.builtAncientCities) {
                builder.append("ancientcity ")
                        .append((int) (key.longValue() >> 32)).append(' ')
                        .append((int) (key.longValue() & 0xFFFFFFFFL)).append(" done\n");
            }
            java.nio.file.Files.write(this.structureFile.toPath(),
                    builder.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ex) {
            getLogger().warning("写 structures.txt 失败:" + ex);
        }
    }

    /* ------------------------------------------------------------ 末地城 */

    /* ------------------------------------------------------------ 远古城市 */

    /* ------------------------------------------------------------ 结构建造任务(分 tick) */

    /** 远古城市:所有件先算好,然后每 tick 挖+铺几件,避免一次性卡顿。 */
    private static final class AncientCityJob {
        final String world;
        final int x;
        final int y;
        final int z;
        final java.util.List<moondream.village.VillageAssembly.Piece> pieces;
        final java.util.List<moondream.village.VillageLayout.PieceLayout> layouts;
        final int minX;
        final int minZ;
        final int maxX;
        final int maxZ;
        int index;
        int carved;
        int placed;
        int floored;
        final java.util.Set<java.util.UUID> affected = new java.util.HashSet<java.util.UUID>();
        final long started = System.currentTimeMillis();

        AncientCityJob(String world, int x, int y, int z,
                       java.util.List<moondream.village.VillageAssembly.Piece> pieces,
                       java.util.List<moondream.village.VillageLayout.PieceLayout> layouts,
                       int minX, int minZ, int maxX, int maxZ) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.pieces = pieces;
            this.layouts = layouts;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
        }
    }

    /** 末地城:同上,一件一件铺。 */
    private static final class EndCityJob {
        final String world;
        final int x;
        final int y;
        final int z;
        final java.util.List<moondream.terrain.EndCityAssembly.Piece> pieces;
        final int minX;
        final int minZ;
        final int maxX;
        final int maxZ;
        int index;
        int carved;
        int placed;
        final java.util.Set<java.util.UUID> affected = new java.util.HashSet<java.util.UUID>();
        final long started = System.currentTimeMillis();

        EndCityJob(String world, int x, int y, int z,
                   java.util.List<moondream.terrain.EndCityAssembly.Piece> pieces,
                   int minX, int minZ, int maxX, int maxZ) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.pieces = pieces;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
        }
    }

    private volatile AncientCityJob activeAncientCity;
    private volatile EndCityJob activeEndCity;

    /** 建造开始时给范围内的玩家提示 + 挂缓慢;每 tick 调一次,顺便给新进入的玩家补上。 */
    private void markBuildingPlayers(World world, int minX, int minZ, int maxX, int maxZ,
                                     java.util.Set<java.util.UUID> affected, boolean announce) {
        for (Player player : world.getPlayers()) {
            final Location location = player.getLocation();
            if (location.getBlockX() < minX - 8 || location.getBlockX() > maxX + 8
                    || location.getBlockZ() < minZ - 8 || location.getBlockZ() > maxZ + 8) {
                continue;
            }
            affected.add(player.getUniqueId());
            if (announce) {
                player.sendMessage("\u00a7c检测到异常波动,你的行动将受到影响");
            }
            // 缓慢 I,持续刷新;建造结束后统一移除
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(
                    org.bukkit.potion.PotionEffectType.SLOW, 60, 0, false, false, false), true);
        }
    }

    /** 建造结束:把缓慢效果撤掉。 */
    private void releaseBuildingPlayers(World world, java.util.Set<java.util.UUID> affected) {
        for (java.util.UUID id : affected) {
            final Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.removePotionEffect(org.bukkit.potion.PotionEffectType.SLOW);
            }
        }
        affected.clear();
    }


    private void tickAncientCities() {
        final World world = this.moonWorld;
        if (world == null) {
            return;
        }
        AncientCityJob job = this.activeAncientCity;
        if (job == null) {
            if (this.pendingAncientCities.isEmpty()) {
                return;
            }
            final AncientCitySite site = this.pendingAncientCities.poll();
            if (site == null || !world.getName().equals(site.world)) {
                return;
            }
            if (!world.isChunkLoaded(site.x >> 4, site.z >> 4) || !playerNear(world, site.x, site.z)) {
                requeueAncientCity(site);   // 同上:预生成阶段不建,等玩家靠近
                return;
            }
            job = planAncientCity(world, site);
            if (job == null) {
                return;
            }
            this.activeAncientCity = job;
            markBuildingPlayers(world, job.minX, job.minZ, job.maxX, job.maxZ, job.affected, true);
        }
        continueAncientCity(world, job);
    }

    /** 只算不写:拼出整座城,算出范围(真正写方块留给 {@link #continueAncientCity})。 */
    private AncientCityJob planAncientCity(World world, AncientCitySite site) {
        final moondream.village.VillageBuilder builder = villageBuilder();
        if (builder == null) {
            return null;
        }
        final moondream.village.VillageLayout.Heights heights = new moondream.village.VillageLayout.Heights() {
            @Override
            public int firstFreeHeight(int bx, int bz) {
                // 返回 y(不是 y+1):件的最底层正好落在 y,不会整体悬空一格
                return site.y;
            }
        };
        final long seed = world.getSeed() ^ ((long) site.x * 341873128712L)
                ^ ((long) site.z * 132897987541L) ^ 0x414E4349454E5459L;
        final java.util.List<moondream.village.VillageAssembly.Piece> pieces =
                builder.planJigsaw(seed, site.x, site.z, heights,
                        "minecraft:ancient_city/city_center", 7, false, 116);
        if (pieces.isEmpty()) {
            getLogger().warning("远古城市拼装结果为空(" + site.x + "," + site.z + "),跳过。");
            return null;
        }
        final java.util.List<moondream.village.VillageLayout.PieceLayout> layouts =
                new java.util.ArrayList<moondream.village.VillageLayout.PieceLayout>(pieces.size());
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (moondream.village.VillageAssembly.Piece piece : pieces) {
            layouts.add(builder.layout(piece, heights));
            minX = Math.min(minX, piece.minX);
            minZ = Math.min(minZ, piece.minZ);
            maxX = Math.max(maxX, piece.maxX);
            maxZ = Math.max(maxZ, piece.maxZ);
        }
        getLogger().info("远古城市开始建造:" + pieces.size() + " 件,范围 "
                + (maxX - minX + 1) + "x" + (maxZ - minZ + 1) + ",中心 " + site.x + "," + site.y + "," + site.z);
        return new AncientCityJob(world.getName(), site.x, site.y, site.z,
                pieces, layouts, minX, minZ, maxX, maxZ);
    }

    /**
     * 把"件下面那一格"全部换成末地石(按件的实际方块逐列取最低点)。
     *
     * <p>远古城市在地下,件底常常正好压在洞穴/空腔上;按你说的做法,
     * 把每列结构方块正下方那格铺成末地石,城市就不会"悬在洞里"。</p>
     *
     * @return 替换了多少格
     */
    private int floorUnder(World world, moondream.village.VillageLayout.PieceLayout layout) {
        final java.util.Map<Long, Integer> lowest = new java.util.HashMap<Long, Integer>();
        for (moondream.village.VillageLayout.Block block : layout.structure) {
            if (block.air()) {
                continue;
            }
            final Long key = Long.valueOf(((long) block.x << 32) ^ (block.z & 0xFFFFFFFFL));
            final Integer current = lowest.get(key);
            if (current == null || block.y < current.intValue()) {
                lowest.put(key, Integer.valueOf(block.y));
            }
        }
        int placed = 0;
        final int minY = world.getMinHeight();
        for (java.util.Map.Entry<Long, Integer> entry : lowest.entrySet()) {
            final int x = (int) (entry.getKey().longValue() >> 32);
            final int z = (int) (entry.getKey().longValue() & 0xFFFFFFFFL);
            final int y = entry.getValue().intValue() - 1;
            if (y <= minY) {
                continue;
            }
            try {
                world.getBlockAt(x, y, z).setType(Material.END_STONE, false);
                placed++;
            } catch (Throwable ignored) {
                // 单格失败不影响整体
            }
        }
        return placed;
    }

    /** 每 tick 挖 + 铺几件;建造期间持续给范围内玩家挂缓慢,建完撤掉。 */
    private void continueAncientCity(World world, AncientCityJob job) {
        final moondream.village.VillageBuilder builder = villageBuilder();
        if (builder == null) {
            releaseBuildingPlayers(world, job.affected);
            this.activeAncientCity = null;
            return;
        }
        final int perTick = Math.max(1, Math.min(8, getConfig().getInt("ancient-city.pieces-per-tick", 2)));
        int done = 0;
        while (job.index < job.pieces.size() && done < perTick) {
            final int i = job.index++;
            final moondream.village.VillageAssembly.Piece piece = job.pieces.get(i);
            try {
                job.carved += moondream.world.TerrainCarver.carveBox(world,
                        piece.minX - 2, piece.minZ - 2, piece.maxX + 2, piece.maxZ + 2,
                        piece.minY - 2, piece.maxY + 2);
                job.placed += builder.placeLayoutBlocks(world, job.layouts.get(i), false);
                job.floored += floorUnder(world, job.layouts.get(i));
            } catch (Throwable t) {
                getLogger().log(java.util.logging.Level.WARNING, "写远古城市结构件失败:" + piece, t);
            }
            done++;
        }
        markBuildingPlayers(world, job.minX, job.minZ, job.maxX, job.maxZ, job.affected, false);
        if (job.index < job.pieces.size()) {
            return;
        }
        this.builtAncientCities.add(villageKey(job.x, job.z));
        saveBuiltVillages();
        releaseBuildingPlayers(world, job.affected);
        getLogger().info("远古城市建造完成:" + job.pieces.size() + " 件 / " + job.placed
                + " 方块 / 挖开 " + job.carved + " 格 / 铺底 " + job.floored + " 格,用时 "
                + (System.currentTimeMillis() - job.started) + "ms。");
        this.activeAncientCity = null;
    }



    private void requeueAncientCity(AncientCitySite site) {
        if (site.attempts < 600) {   // 约 10 分钟;区块一直不加载就放弃
            this.pendingAncientCities.add(site.next());
        }
    }




    /** 读一个远古城市结构件(资源在 {@code ancient_city/} 下)。 */
    public moondream.nbt.StructureTemplate ancientTemplate(String name) {
        final moondream.nbt.StructureTemplate cached = this.ancientTemplates.get(name);
        if (cached != null) {
            return cached;
        }
        try (java.io.InputStream in = getResource("ancient_city/" + name + ".nbt")) {
            if (in == null) {
                getLogger().warning("插件里没有远古城市结构件:ancient_city/" + name + ".nbt");
                return null;
            }
            final moondream.nbt.StructureTemplate template = moondream.nbt.StructureTemplate.load(in);
            this.ancientTemplates.put(name, template);
            return template;
        } catch (Throwable t) {
            getLogger().log(java.util.logging.Level.WARNING, "读取远古城市结构件失败:" + name, t);
            return null;
        }
    }


    /**
     * 结构附近有没有玩家。
     *
     * <p>Chunky 预生成时区块也会触发 {@code ChunkLoadEvent},如果不管这一点,
     * 结构就会在预生成阶段被盖出来(还会拖慢预生成)。所以规定:
     * <b>只有在玩家附近的出生点才会真正开建</b>,否则一直排队等你飞过去。</p>
     */
    private boolean playerNear(World world, int x, int z) {
        final int range = Math.max(16, getConfig().getInt("structures.build-range", 128));
        final int rangeSq = range * range;
        for (Player player : world.getPlayers()) {
            final int dx = player.getLocation().getBlockX() - x;
            final int dz = player.getLocation().getBlockZ() - z;
            if (dx * dx + dz * dz <= rangeSq) {
                return true;
            }
        }
        return false;
    }

    private void tickEndCities() {
        final World world = this.moonWorld;
        if (world == null) {
            return;
        }
        EndCityJob job = this.activeEndCity;
        if (job == null) {
            if (this.pendingEndCities.isEmpty()) {
                return;
            }
            final EndCitySite site = this.pendingEndCities.poll();
            if (site == null || !world.getName().equals(site.world)) {
                return;
            }
            if (!world.isChunkLoaded(site.x >> 4, site.z >> 4) || !playerNear(world, site.x, site.z)) {
                requeueSite(site);   // 没加载或附近没人:继续排队,等玩家过来再建
                return;
            }
            job = planEndCity(world, site);
            if (job == null) {
                return;
            }
            this.activeEndCity = job;
            markBuildingPlayers(world, job.minX, job.minZ, job.maxX, job.maxZ, job.affected, true);
        }
        continueEndCity(world, job);
    }

    /** 只算不写:拼出一整座末地城,算出范围。 */
    private EndCityJob planEndCity(World world, EndCitySite site) {
        final java.util.List<moondream.terrain.EndCityAssembly.Piece> pieces =
                moondream.terrain.EndCityAssembly.plan(
                        world.getSeed() ^ ((long) site.x * 341873128712L) ^ ((long) site.z * 132897987541L),
                        site.x, site.y, site.z, 64,
                        new moondream.terrain.EndCityAssembly.Sizes() {
                            @Override
                            public int[] of(String name) {
                                final moondream.nbt.StructureTemplate template = template(name);
                                return template == null ? null : new int[]{template.sizeX, template.sizeZ};
                            }
                        });
        if (pieces.isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (moondream.terrain.EndCityAssembly.Piece piece : pieces) {
            minX = Math.min(minX, piece.x);
            minZ = Math.min(minZ, piece.z);
            maxX = Math.max(maxX, piece.x + 16);
            maxZ = Math.max(maxZ, piece.z + 16);
        }
        getLogger().info("末地城开始建造:" + pieces.size() + " 件,中心 " + site.x + "," + site.y + "," + site.z);
        return new EndCityJob(world.getName(), site.x, site.y, site.z, pieces, minX, minZ, maxX, maxZ);
    }

    /** 每 tick 铺几件;建造期间持续给范围内玩家挂缓慢,建完撤掉。 */
    private void continueEndCity(World world, EndCityJob job) {
        final int perTick = Math.max(1, Math.min(8, getConfig().getInt("structures.pieces-per-tick", 3)));
        int done = 0;
        while (job.index < job.pieces.size() && done < perTick) {
            final moondream.terrain.EndCityAssembly.Piece piece = job.pieces.get(job.index++);
            try {
                if (placePiece(world, piece)) {
                    job.placed++;
                }
            } catch (Throwable t) {
                getLogger().log(java.util.logging.Level.WARNING, "生成末地城结构件失败:" + piece, t);
            }
            done++;
        }
        markBuildingPlayers(world, job.minX, job.minZ, job.maxX, job.maxZ, job.affected, false);
        if (job.index < job.pieces.size()) {
            return;
        }
        this.builtEndCities.add(villageKey(job.x, job.z));
        saveBuiltVillages();
        releaseBuildingPlayers(world, job.affected);
        getLogger().info("末地城建造完成:" + job.placed + "/" + job.pieces.size() + " 件,挖开 "
                + this.carvedEndCity + " 格,用时 " + (System.currentTimeMillis() - job.started) + "ms。");
        this.activeEndCity = null;
    }



    /**
     * 按原版结构件拼一座末地城。
     *
     * <p>两种组合(和原版 {@code EndCityPieces} 的两类一致):</p>
     * <ul>
     *   <li>小房子:{@code base_floor}(10x4x10)+ {@code base_roof}(12x2x12)</li>
     *   <li>塔:{@code tower_base}(7x7x7)+ 1~2 层 {@code tower_piece}(7x4x7)+ {@code tower_top}(9x5x9)</li>
     * </ul>
     */
    private void buildBridge(World world, int fromX, int y, int fromZ, int toX, int toZ) {
        final int dx = toX - fromX;
        final int dz = toZ - fromZ;
        final boolean alongX = Math.abs(dx) >= Math.abs(dz);
        final int span = alongX ? Math.abs(dx) : Math.abs(dz);
        final int steps = Math.max(1, (int) Math.round(span / 4.0D));
        final int stepX = alongX ? Integer.signum(dx) * 4 : 0;
        final int stepZ = alongX ? 0 : Integer.signum(dz) * 4;
        final int rotation = alongX ? (dx >= 0 ? 1 : 3) : (dz >= 0 ? 0 : 2);

        for (int i = 0; i < steps; i++) {
            placeCentered(world, "bridge_piece", fromX + stepX * i, y, fromZ + stepZ * i, rotation);
        }
        placeCentered(world, "bridge_end", fromX + stepX * steps, y, fromZ + stepZ * steps, rotation);
    }


    /** 盖一个结构件(位置和旋转由 {@link moondream.terrain.EndCityAssembly} 算好)。 */
    private boolean placePiece(World world, moondream.terrain.EndCityAssembly.Piece piece) {
        final moondream.nbt.StructureTemplate template = template(piece.name);
        if (template == null) {
            return false;
        }
        // 和村庄一样:先把这件占的地形挖空再放,否则塔会半截埋在山坡里。
        // 原版是"结构先于地形"(Beardifier 减密度),我们只能反过来补这一步。
        final int width = moondream.nbt.StructureRotation.rotatedSizeX(
                template.sizeX, template.sizeZ, piece.rotation);
        final int depth = moondream.nbt.StructureRotation.rotatedSizeZ(
                template.sizeX, template.sizeZ, piece.rotation);
        // 先把这件占的地形挖开(每列一直挖到该列地表以上 2 格),否则旁边山头高出来的
        // 部分会把件的上半截埋住,看起来就像"被一刀砍掉一半"。
        this.carvedEndCity += moondream.world.TerrainCarver.carveBoxUpToGround(world, noiseTerrain(),
                piece.x, piece.z, piece.x + width - 1, piece.z + depth - 1,
                piece.y, piece.y + template.sizeY);
        placeTemplate(world, template, piece.x, piece.y, piece.z, piece.rotation, piece.overwrite);
        return true;
    }

    /** 以 (centerX, centerZ) 为中心、按 {@code rotation} 旋转后盖一个结构件。 */
    private void placeCentered(World world, String name, int centerX, int y, int centerZ, int rotation) {
        final moondream.nbt.StructureTemplate template = template(name);
        if (template == null) {
            return;
        }
        final int width = moondream.nbt.StructureRotation.rotatedSizeX(
                template.sizeX, template.sizeZ, rotation);
        final int depth = moondream.nbt.StructureRotation.rotatedSizeZ(
                template.sizeX, template.sizeZ, rotation);
        placeTemplate(world, template, centerX - width / 2, y, centerZ - depth / 2, rotation, true);
    }

    /**
     * 把一个结构件盖到世界里:坐标和方块状态一起旋转。
     *
     * <p>只转坐标不转状态的话,楼梯会朝反、柱子轴会横过来,所以
     * {@code facing} / {@code axis} / {@code rotation} 都要跟着转(见
     * {@link moondream.nbt.StructureRotation})。箱子按原版的 facing 放,再挂
     * {@code end_city_treasure} 表。</p>
     */
    private void placeTemplate(World world, moondream.nbt.StructureTemplate template,
                               int originX, int originY, int originZ, int rotation, boolean overwrite) {
        final int minY = world.getMinHeight();
        final int maxY = world.getMaxHeight();
        int placed = 0;
        int supported = 0;

        // 按 y 从低到高排:先放墙体/地板,再放墙上的旗帜、龙首、按钮 ——
        // 不然依附方块先落到空气上,服务器一更新就会把它弹掉。
        final int count = template.blocks.length;
        final Integer[] order = new Integer[count];
        for (int i = 0; i < count; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, new java.util.Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Integer.compare(template.blocks[a][1], template.blocks[b][1]);
            }
        });

        for (Integer index : order) {
            final int[] block = template.blocks[index];
            final String rawState = template.palette[block[3]];
            if ("minecraft:air".equals(rawState)) {
                // <b>一律不写空气块</b>。原版写空气是为了"不覆盖前面的件",
                // 但我们的件之间会互相重叠(tower_base 压在楼层件上、ship 压着桥),
                // 后放的件的空气体就会把前一件切掉一半 —— 玩家看到的就是"平板/半截"。
                // 洞/空腔由上一步的挖方保证,不需要靠写空气来清。
                continue;
            }
            if (rawState.startsWith("minecraft:structure_block") || rawState.startsWith("minecraft:jigsaw")
                    || rawState.startsWith("minecraft:barrier") || rawState.startsWith("minecraft:structure_void")) {
                continue;
            }
            // 和原版 placeInWorld 一样:world = origin + transform(局部坐标, 旋转)
            final int[] xz = moondream.nbt.StructureRotation.rotatePivot(block[0], block[2], rotation);
            final int x = originX + xz[0];
            final int y = originY + block[1];
            final int z = originZ + xz[1];
            if (y <= minY || y >= maxY) {
                continue;
            }
            final String state = moondream.nbt.StructureRotation.rotateState(rawState, rotation);

            // 墙上的东西:先把背后的墙补上,否则会被服务器当成"失去支撑"弹掉
            final int[] support = supportOffset(state);
            if (support != null) {
                final org.bukkit.block.Block behind = world.getBlockAt(
                        x + support[0], y + support[1], z + support[2]);
                if (!behind.getType().isSolid()) {
                    behind.setType(Material.PURPUR_BLOCK, false);
                    supported++;
                }
            }

            if (state.startsWith("minecraft:chest") || state.startsWith("minecraft:trapped_chest")) {
                try {
                    world.getBlockAt(x, y, z).setBlockData(Bukkit.createBlockData(state), false);
                } catch (Throwable t) {
                    world.getBlockAt(x, y, z).setType(Material.CHEST, false);
                }
                queueLootChest(world.getName(), x, y, z, "end_city_treasure");
                placed++;
                continue;
            }
            try {
                world.getBlockAt(x, y, z).setBlockData(Bukkit.createBlockData(state), false);
                placed++;
            } catch (Throwable ignored) {
                // 1.13 的个别方块名 1.20.1 没有,跳过就好
            }
        }
        getLogger().info("末地城 " + template.sizeX + "x" + template.sizeY + "x" + template.sizeZ
                + " 盖在 " + originX + "," + originY + "," + originZ
                + " 旋转 " + (Math.floorMod(rotation, 4) * 90) + "°,方块 " + placed + " 个"
                + (supported > 0 ? ",补支撑 " + supported + " 块" : "") + "。");
    }

    /**
     * 需要依附方块的类型 → 它背后(或脚下)那个格子的偏移。
     *
     * <p>墙上的旗帜/龙首/告示牌、按钮、拉杆、梯子、火把都会在失去支撑时被服务器弹掉。
     * 返回 null 表示这个方块不需要支撑。</p>
     */
    private static int[] supportOffset(String state) {
        final boolean wallMounted = state.contains("wall_banner") || state.contains("wall_head")
                || state.contains("wall_sign") || state.contains("wall_torch")
                || state.contains("wall_hanging_sign");
        final boolean attached = wallMounted || state.contains("button") || state.contains("lever")
                || state.contains("ladder") || state.contains("tripwire_hook")
                || state.contains("torch") || state.contains("carpet");
        if (!attached) {
            return null;
        }
        // face=floor/ceiling 的按钮/拉杆是贴在地面/天花板上的
        if (state.contains("face=floor") && !wallMounted) {
            return new int[]{0, -1, 0};
        }
        if (state.contains("face=ceiling") && !wallMounted) {
            return new int[]{0, 1, 0};
        }
        if (state.contains("facing=north")) {
            return new int[]{0, 0, 1};
        }
        if (state.contains("facing=south")) {
            return new int[]{0, 0, -1};
        }
        if (state.contains("facing=east")) {
            return new int[]{-1, 0, 0};
        }
        if (state.contains("facing=west")) {
            return new int[]{1, 0, 0};
        }
        // 立在地上的火把/地毯之类:支撑在下面
        return new int[]{0, -1, 0};
    }

    /** 给 /moondream status 用的概览。 */
    public List<String> statusLines() {
        List<String> lines = new ArrayList<String>();
        World world = this.moonWorld;
        lines.add("世界名: " + worldName() + (world == null ? " (未创建)" : " (已就绪)"));
        if (world != null) {
            Location spawn = world.getSpawnLocation();
            lines.add("出生点: " + spawn.getBlockX() + "," + spawn.getBlockY() + "," + spawn.getBlockZ()
                    + "  玩家 " + world.getPlayers().size() + " 人");
            final File folder = world.getWorldFolder();
            lines.add("文件夹: " + folder.getName() + "  "
                    + (folder.isDirectory() ? "磁盘上存在" : "§c磁盘上不存在(只在内存里)")
                    + (new File(folder, MARKER_FILE).isFile() ? "" : "  §e无 MoonDream 标记"));
        }
        lines.add("虚空线: y<" + voidY());
        if (heightMode()) {
            int threshold = configuredHeight();
            lines.add("高度触发: 开启,y ≥ " + threshold + ",重新武装线 y < " + (threshold - rearmBelow())
                    + "(建造上限只限制放方块,玩家的 Y 不受限制)");
        } else {
            lines.add("高度触发: 关闭(enter.height-mode: false)");
        }
        lines.add("进近/再入: 地面上方 " + descentHeight() + " 格开始,"
                + (this.descent.slowFall() ? "缓降" : "自由下落")
                + (this.descent.cancelFallDamage() ? " + 免摔落伤害" : ""));
        lines.add("死亡: 回主世界重生点(床/锚)");
        lines.add("月球重力: " + (getConfig().getBoolean("gravity.moon.enabled", true)
                ? "低重力(跳跃+" + getConfig().getInt("gravity.moon.jump-boost", 2)
                        + (getConfig().getBoolean("gravity.moon.slow-falling", true) ? ",缓降" : "") + ")"
                : "正常"));
        lines.add("正在缓降的玩家: " + this.descent.descendingCount() + " 人");
        lines.add("远古城市: " + (getConfig().getBoolean("ancient-city.enabled", true)
                ? "开启(间距 " + getConfig().getInt("ancient-city.spacing", 24)
                        + " / 分离 " + getConfig().getInt("ancient-city.separation", 8)
                        + ",高度 " + getConfig().getInt("ancient-city.min-y", 10) + "~"
                        + getConfig().getInt("ancient-city.max-y", 50)
                        + "),已盖 " + builtAncientCityCount() + " 座,排队 " + pendingAncientCityCount() + " 座"
                : "关闭"));
        lines.add("村庄: 已移除(不再生成)");
        lines.add("构建: " + BUILD_TAG);
        lines.add("战利品表: " + (lootTablesAvailable()
                ? "已加载" : "§c未加载 —— 重启一次服务器(数据包只在启动时读)"));
        lines.add("地形引擎: " + terrainStatus());
        lines.add("记录中的落点: " + this.returnPoints.size() + " 个");
        if (world != null) {
            // 旧区块体检:出生点那一列如果有"比实心方块更高的非实心方块"(水/雪/草),
            // 基本就是旧生成器留下的东西
            final int solid = findSolidGroundY(world, 0, 0);
            final int highest = world.getHighestBlockYAt(0, 0);
            if (highest > solid + 1) {
                lines.add("§e出生点那一列 y=" + (solid + 1) + ".." + highest
                        + " 是非实心方块(水/雪之类)→ 这个存档有旧生成器留下的东西,"
                        + "删掉 world/" + worldName() + " 重新生成才干净。");
            }
        }
        if (this.worldConflict) {
            lines.add("§c世界名冲突: world/" + worldName()
                    + " 是别的插件建的(生成器不是 MoonDream),已拒绝进入。"
                    + "处理办法见启动日志。");
        }
        if (this.worldForeign) {
            lines.add("§e这个存档不是 MoonDream 首次生成的(缺 " + MARKER_FILE
                    + "),旧区块里可能有以前留下的水/草;删掉或改名 world/" + worldName() + " 才会重建。");
        }
        if (this.worldFailure != null) {
            lines.add("§c建世界失败: " + this.worldFailure);
        }
        return lines;
    }
}
