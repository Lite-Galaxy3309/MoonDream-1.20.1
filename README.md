# MoonDream (Paper 1.20.1)

自管一个月球世界:世界由插件自己建(`WorldCreator` + 自带生成器),地形直接解释
[the-moon](https://modrinth.com/datapack/the-moon) 的 `noise_settings` JSON,
不依赖 DreamGenerator / SkyLands。

- **主世界飞到 y ≥ 700 → 进入月球**(唯一入口,睡觉不触发),轨道进近:出生点上方 400 格缓降
- **月球里飞到 y ≥ 700 → 再入主世界**:回到原落点上方 400 格缓降
- 死在月球 → 直接回主世界重生点(床/锚)
- 落点落盘在 `plugins/MoonDream/return-points.yml`,重启不会把人锁在月球里
- 月面有环形山、金块、铜树/月面基地、原版末地城,以及**原版平原村庄**(拼图结构、有村民和铁傀儡)
- `/moondream status|enter|leave|terrain|reload|find <base|tree|endcity|village>`

## 进入方式

| 方向 | 配置 | 触发 |
|---|---|---|
| 进 | `enter.height-mode: true` + `enter.height` | 主世界 `y ≥ 700` |
| 出 | 同上 | **月球里** `y ≥ 700` |

**进场**:聊天栏显示 `已进入轨道,正在进近...`,然后在月面出生点上方 **400 格**出现,
以约 10 格/秒缓降(400 格 ≈ 40 秒),落地自动撤掉缓降效果。

**离场**:在月球里飞到 `y ≥ 700`(鞘翅飞得上去,玩家 Y 不受建造上限限制),
聊天栏显示 `执行大气层再入程序...`,回到你原本落点的地面上方 400 格,同样缓降。
掉进虚空也算再入,走同一套流程。

**死亡**:不回原位,直接回**主世界的重生点**(优先你自己的床/锚,没有就是世界出生点)。
死亡不会触发 400 格缓降。

**缓降 / 免伤**(`descent:` 段):

```yaml
descent:
  height: 400
  slow-fall: true            # true=缓降;false=直接掉下来
  cancel-fall-damage: true   # 两种模式都免疫摔落伤害(兜底)
```

缓降用的是缓慢下落效果,**本身免疫摔落伤害**;同时每 0.5 秒把 `fallDistance` 清零,
并且摔落伤害事件也会被取消 —— 就算药水被牛奶喝掉或者超时,也不会摔死。

防来回弹:`rearm-below`(默认 16)。被传送走之后先"解除武装",只有掉回
`700 - 16 = 684` 以下才重新可以触发;缓降途中的玩家也不会被高度触发重复命中。

构建:`scripts/build-moondream.cmd` → `MoonDream-1.20.1\target\MoonDream-1.20.1.jar`

---

## 1. 地形是怎么来的

`the_moon_settings.json`(111 KB,508 个节点)是**数据**,不是 Java 代码。1.20.1 的原版
`NoiseBasedChunkGenerator` 造不出它,原因有两个:

1. 它用了 1.21.2 才有的 `find_top_surface`,1.19.4/1.20.1 的 registry 里没有这个类型;
2. 它引用了 15 个有名字的原版密度函数(`minecraft:overworld/*`、`minecraft:y`、
   `shift_x`、`shift_z`),这些在 1.20.1 里是 data 文件,而插件拿不到。

所以这里把整条管线自己实现了:

| 层 | 文件 | 说明 |
|---|---|---|
| 噪声 | `gen/noise/*` | Xoroshiro128++、Perlin、`NormalNoise`、`BlendedNoise`,以及 `RandomState` 那套种子推导(`fromHashOf("minecraft:<id>")`、`fromHashOf("minecraft:terrain")`),逐行照 23w13a_or_b 反编译源码 |
| 密度函数 | `gen/df/Nodes.java` | 30 种节点:constant/add/mul/min/max/abs/square/cube/half_negative/quarter_negative/squeeze/clamp/y_clamped_gradient/noise/shifted_noise/weird_scaled_sampler/range_choice/interpolated/flat_cache/cache_2d/blend_density/invert/find_top_surface… |
| JSON 解析 | `gen/df/DensityParser.java` | the_moon 的 `noise_router.final_density` 直接解析成节点树 |
| 原版具名函数 | `gen/df/VanillaGraph.java` | `overworld/continents|erosion|ridges|offset|factor|jaggedness|depth|sloped_cheese|caves/*` 的完整定义(含 `TerrainProvider` 那几棵三次样条) |
| 区块填充 | `terrain/NoiseTerrain.java` | 4x8x4 格点 + 三线性插值(和 `NoiseChunk` 一致),`density > 0` 放末地石 |

### 离线探针验证(不启动服务器)

`_tools/moonprobe2/` 里的三个探针直接跑密度函数,把"月面高度"打出来:

- `TerrainStats 1234 256 32`(±4096 方块、289 个区块采样):
  `min = -50, mean = 65.1, max = 179`,高度分布铺满 16..185 —— 和主世界一样是
  "深海盆地 / 平原 / 高地 / 山地"的分布,不是一条平线,也没有整列虚空。
- `TerrainStats 1234 8 1`(原点附近 17x17 区块):`min=-1 mean=38.6 max=56` ——
  原点这一片恰好是深海气候(`continents ≈ -0.51`、`offset ≈ -0.73`),所以整片偏低。
  这是 the_moon 数据本身的结果,不是 bug。
- 速度:探针里约 **22–36 ms/采样区块**(每块 16 列);真实生成每块 256 列,约 **50 ms/区块**
  (`MoonHeightProbe` 实测 25 块 1246 ms)。生成器已声明 `isParallelCapable()`,不占主线程。

**重要预期**:the_moon 的 `final_density` 复用的是主世界那套
`continents/erosion → offset/factor` 样条(`slide` 常数 `0.1171875` / `-0.078125`
就是主世界那组),所以月面是"**去掉水的、铺着末地石的主世界地形**":
有深海盆地、有高山,没有环形山。想要环形山的话得另写地形,不是在 JSON 里调参数。

## 2. 与原版的差异(全部列出来)

| 项 | 状态 | 原因 |
|---|---|---|
| 密度函数图 | 逐节点一致 | 节点语义照反编译源码 |
| 噪声与种子推导 | 逐行一致,但**没法离线对拍真实的原版输出** | 没有可运行的 1.21.3 参考 |
| `interpolated` 4x8x4 + 三线性 | 一致 | 按 `NoiseChunk` 的 `lerp3` |
| aquifer | 跳过 | `default_fluid: cave_air`,本来就没有水;原版这里写的 `cave_air` 方块和空气在玩法上没区别 |
| ore vein | 跳过 | 设置里 `ore_veins_enabled: false` |
| `surface_rule` | **未实现,但结论是"不影响"** | 单一群系 `the_moon:moon` 下所有 `biome`/`temperature` 分支都不成立,可达结果全是 `end_stone`,而 `end_stone` 就是 `default_block` |
| 金块 `the_moon:moon_gold` | 改为"低概率小团":每区块 12% 出一团、每团 1~5 块,只埋末地石 | 原版 ore 的随机序列没法逐块复刻;原数据包 `size 9` 在月面上太扎眼 |
| 铜树 / `lunar_base` | **已实现**(静态最终形态) | 见下面"月面结构" |
| 基岩层 | 没有 | the_moon 的规则把 `bedrock_floor` 也换成了末地石 |
| `invert` / `find_top_surface` | 语义**反推** | 1.21.2 才有,手上只有 1.19.4 反编译源码 |
| 群系 | 用 `THE_END` 顶替 | 插件注册不了自定义群系;自然只会刷末影人 |
| 天色/雾 | 主世界正午 | the_moon 的 `sky_color #78a7ff` / `fog_color #c0d8ff` 正好等于主世界正午,只有 end skybox 和 `ambient_light: 0` 做不到 |
| 环形山 `CRATER_*` | **已实现** | 照 `CraterFeature` 的球体裁剪;三档概率/半径/深度照原版 |
| 战利品表 | **已实现(原版表)** | 从 `VanillaChestLoot.java` 导出成数据包,箱子挂真 `LootTable` |
| 平原村庄 | **已实现(原版拼图)** | 125 个原版 `.nbt` + 17 个 template_pool + `JigsawPlacement` 移植 |
| 村庄僵尸变种 | **默认关掉** | 池子里的僵尸变种元件整个丢掉,保证每座村庄都有活村民和铁傀儡;`village.zombie-variants: true` 才是原版那套随机僵尸村 |
| 村庄起点 | 用区块中心(原版用区块最小角) | 差 8 格,只影响村庄落在网格里的具体位置,不影响拼装 |
| 村庄 feature(橡树/花/干草堆) | 按原版形状手搭 | 原版靠 surface rule 造草方块,月球上全是末地石;花会先铺一层草方块 |
| 村庄的桥/坡道 | 直接贴着地形放 | 原版也是 `beard_thin`,不做逐格整平 |

### 月面结构(愚人节 23w13a_or_b)

**`lunar_base`** —— 原版是 `MoonBaseBuilder`:先落一个着陆器,再花 200 tick 慢慢长出一棵铜树。
我们直接生成最终形态:

| 部位 | 方块 |
|---|---|
| 着陆器 | `RAW_COPPER_BLOCK`(中心)+ `WAXED_COPPER_BLOCK`(顶)+ 四向 `WAXED_CUT_COPPER_STAIRS` |
| 天线/支柱 | 四向 `LIGHTNING_ROD` + 四个对角 `POLISHED_BASALT`(两根上面挂 `CHAIN`) |
| 铜树 | 递归分枝,锈值 <40/<60/<80 决定 `WAXED_COPPER_BLOCK`/`EXPOSED`/`WEATHERED`/`OXIDIZED`,枝头用切制变体 |
| 枝头装饰 | 到地表放 `CHEST`;朝下枝头随机 `END_ROD` / `SOUL_LANTERN` / `CHAIN`;其余长叶子 |
| 叶子 | 原版 `copper_spleaves`(1.20.1 没有)→ 配置项 `copper-tree-leaves`,默认 `OXIDIZED_COPPER` |

**潜影盒已剔除**:原版"枝头没到地表"时会放 `GREEN_SHULKER_BOX`(带 `MOON_LAB` 表),
这里改成**箱子**,仍然挂 `MOON_LAB` 表。

**触发方式**(对应原版 placed_feature):

```
每区块 roll 一次(terrain.lunar-base-chance,默认 0.002 ≈ 1/500;原版 1/1024)
  → 取区块正中 (7,7) 那列的地表 y
  → 要求中心 5x5 地面高度差 ≤ 2
  → 生成着陆器 + 铜树
```

整座结构必须落在同一个区块里(生成器按区块写),超出 1..14 的部分会被裁掉。

**方块朝向**:楼梯和避雷针朝外(`FACING = 外侧的反方向`,和原版一致),树干侧面的
磨制黑石按钮贴在树干上朝外 —— 这些走 `ChunkData#setBlock(x,y,z,BlockData)`,
不是只写 Material。

**白色灰烬**:原版月球群系的 `ambient_particle: white_ash, 0.001`。群系粒子由客户端画,
插件改不到,这里用服务端每 0.5 秒给玩家周围补 `ambient-particles-per-cycle` 个
`Particle.WHITE_ASH` 来近似(`ambient-particles: false` 可关)。

### 箱子里的战利品(原版表,不是自己掷)

`VanillaChestLoot.java` 里那两张表是这样搬过来的:

| 原版 | 插件里 |
|---|---|
| `BuiltInLootTables.MOON_RESUPLY`(`chests/moon_resuply`) | `<world>/datapacks/moondream_loot/data/moondream/loot_tables/chests/moon_resuply.json` |
| `BuiltInLootTables.MOON_LAB`(`chests/moon_lab`) | 同目录 `moon_lab.json` |

- JSON 是从源码**机械导出**的(池 / 权重 / 数量区间 / `enchant_randomly` 都照抄),
  共 26 + 102 条,只剔掉了 1.20.1 不存在的愚人节物品 `AIR_BLOCK`、`PACKED_AIR`。
- 生成箱子后,插件在区块加载时调用
  `Chest#setLootTable(Bukkit.getLootTable("moondream:chests/..."))` + `setSeed(...)`,
  **开箱时才由原版掷** —— 不是插件自己乱抽。
- 数据包在 `createWorld()` 之前写入;如果世界已经加载过了才补上,需要重启一次才生效,
  日志里会提示(`找不到战利品表 … 数据包还没被加载`)。

### 环形山

| 档 | 概率(原版 `onAverageOnceEvery`) | 半径 | 深度 |
|---|---|---|---|
| small | 1/4 = `0.25` | 4~7 | 2~3 |
| large | 1/12 ≈ `0.0833` | 12~15 | 3~5 |
| mega | 1/256 ≈ `0.0039` | 32~48 | 8~16 |

`CraterFeature` 的算法原样照搬:`n3 = (depth² + radius²) / (2*depth)`,球心在地表上方
`n3 - depth`,球内非空气方块变空气。mega 的球半径能到 80 格,会跨好几个区块,
所以这里对周围 ±4 个区块的候选逐一检查,只裁与本区块相交的部分。
被挖过的列不会再放基地/铜树(免得结构悬空)。

单独的**铜树**(不带着陆器)由 `terrain.copper-tree-chance`(默认 0.01)控制;
`lunar_base` 触发的那一块不会再额外长树。

### 平原村庄(`village_plains`,原版拼图结构)

**不是单个结构块**:一整套 `JigsawPlacement` 移植,从市中心的水井/集会点出发,
沿街道一路接房子、装饰、村民、铁傀儡,和原版一样是"几十件自然连在一起"的村庄。

| 层 | 文件 | 说明 |
|---|---|---|
| 数据 | `resources/village/structures/**` | 125 个原版 `.nbt`(从 1.20.1 服务端 jar 原样取出) |
| 数据 | `resources/village/pools/**` | 17 个 `template_pool` JSON |
| 模板 | `village/VillageTemplate.java` | 读 `.nbt`(含方块 NBT 和 `entities`) |
| 模板池 | `village/VillagePools.java` | 权重展开、`fallback`、四种 `element_type` |
| 拼装 | `village/VillageAssembly.java` | `JigsawPlacement` + `Placer.tryPlacingChildren` 逐行移植 |
| 处理器 | `village/VillageRules.java` | `mossify_N_percent` / `street_plains` / `farm_plains` |
| 展开 | `village/VillageLayout.java` | `StructureTemplate#placeInWorld` + `GravityProcessor` + `JigsawReplacementProcessor` |
| 写世界 | `village/VillageBuilder.java` | 方块、垫土、feature、实体、箱子战利品 |

参数完全照 `data/minecraft/worldgen/structure/village_plains.json`:
`size 6`、`max_distance_from_center 80`、`use_expansion_hack true`、
`project_start_to_heightmap WORLD_SURFACE_WG`、`start_height {absolute: 0}`、
`terrain_adaptation beard_thin`、放置网格 `34 / 8`。

**拼装细节(都对着源码改过,踩过的坑写在这里)**:

- `JigsawBlock.canAttach`:父件 `front` 的反方向 == 子件 `front`;`joint=aligned` 还要 `top` 相同;
  父件 `target` == 子件 `name`。
- **空地模型**(最容易错的一条):连接点落在父件包围盒**里面**时,原版会把"空地"换成
  *父件自己的包围盒*,要求子件整个包进去(街道件 16x16 的四个空角就是给房子留的);
  否则才用"允许范围 − 已放置的所有件"。少了这条,街道能接街道、房子一间都接不上。
- expansion hack:高度 ≤ 16 的件在垂直方向预留下一层池子的高度(`max(expand+1, 高度)`)。
- `terrain_matching`(街道)逐列贴地,`rigid`(房子/市中心)整块平移;
  原点的 y 用 `bbox.minY + groundLevelDelta` 对齐地表 + 1 的口径算。

**结果**(`scripts/check-village.cmd`,不启动服务器、32 座村庄):
平均 **114 件 / 1.27 万方块 / 9 个村民 / 1 个铁傀儡**;
残留 jigsaw 方块 `0` 个,方块级冲突平均 `1` 处以内(包围盒互相嵌套是正常的 —— 房子就住在
街道件包围盒的空角里,原版也这样)。

拼装阶段的两条不变量由探针把关:每件 `包围盒底面 == 件原点`(否则方块会整体错位)、
街道在起伏地形上必须逐列贴地。

**实体**:村民(含小孩、傻子)、铁傀儡、猫、马、牛、猪、羊都从 `.nbt` 的 `entities` 里刷,
坐标按 `StructureTemplate#transform` 旋转,并 `setPersistent(true)`(对应原版 `PersistenceRequired`)。
铁傀儡 `PlayerCreated=0`,不会打玩家;村民职业是 `none`,会自己去认领村里的工作台。

**箱子**:`.nbt` 里的 `LootTable` 直接从原版注册表取
(`Bukkit.getLootTable("minecraft:chests/village/village_...")`),**开箱时才由原版掷**。

**放置与建造**:

- 生成阶段只登记(拼图结构跨十几个区块,区块生成时写不了);
- 插件每 10 tick 铺 `village.pieces-per-tick`(默认 3)件,全部铺完再刷实体 —— 一座村庄十几秒盖完;
- `plugins/MoonDream/villages.txt` 记录每座村庄是 `done` 还是 `building`:
  盖完的不再重复盖;盖到一半服务器重启了,下次进服会把那座村重盖一遍
  (同种子同地形 → 拼装结果完全一样,方块写入本身幂等,不会变成两座村);
- `/moondream find village` 可以定位下一座村庄(不加载区块、不写世界);
- 地形门槛:中心列必须在自然地表上,整块 16x16 高低差 ≤ 10,且不和末地城出生点重叠;
  不满足就整座跳过(宁可没有,也不要一座挂在山崖上的村子)。


`invert` 用离线探针选:三种候选算出的 `preliminary_surface_level` 与真实顶面对比,
`reciprocal` 命中率最高(37/81,`neg` 8/81)。想换:
`-Dmoondream.invert=neg|one_minus|reciprocal`。

## 3. 部署

```
plugins/
  MoonDream-1.20.1.jar
```

1. 如果之前用 SkyLands 的 `moon` 世界(id `moon`)生成过,**先删掉 `world/moon` 文件夹**,
   两个生成器不一样,旧区块和新区块之间会有接缝。
2. SkyLands 的 `config.yml` 里那条 `worlds.moon` 建议删掉,否则睡觉时可能被 SkyLands
   抢走(它用的是旧的近似生成器)。
3. 首次进服:`/moondream status` 看地形引擎是否 `the_moon JSON`,再 `/moondream enter`。

## 4. 已知性能

- 每区块约 50–60 ms(纯密度计算),属于原版同级别量级;建议预生成。
- 金块生成在 `NoiseTerrain` 里同步做完,不额外开阶段。
- 村庄:拼装是纯计算(只问地形引擎要地表高度,不加载区块),一次约几十毫秒;
  写方块分 tick 摊开,每 10 tick 最多 `village.pieces-per-tick`(默认 3)件
  ≈ 400~600 方块,一座 1.3 万方块的村庄二十秒左右盖完。
- 村庄只在出生区块判定,半径 80 格,最多跨 11x11 个区块;写方块时会按需加载这些区块
  (原版结构生成也是这么做的)。
