package moondream.terrain;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * 把愚人节月球的两张战利品表以<b>数据包</b>的形式装进月球世界。
 *
 * <p>为什么不自己在插件里重掷?因为那样就不是原版那张表了。原版是
 * {@code RandomizableContainerBlockEntity.setLootTable(..., BuiltInLootTables.MOON_RESUPLY / MOON_LAB)},
 * 箱子打开时才由原版掷。插件做不到注册 LootTable,但可以做两件事:</p>
 * <ol>
 *   <li>把 {@code VanillaChestLoot.java} 里这两张表<b>机械导出</b>成
 *       {@code data/moondream/loot_tables/chests/*.json},写进
 *       {@code <world>/datapacks/moondream_loot/};</li>
 *   <li>生成箱子后,用 {@code Chest#setLootTable(Bukkit.getLootTable(key))} 挂上去 ——
 *       内容和原版一模一样,而且是开箱时才生成。</li>
 * </ol>
 *
 * <p>因为数据包要在世界加载时就被读到,{@link #install} 必须在 {@code createWorld()} 之前调用。
 * 如果世界已经加载完了才装上,需要重启一次才生效(日志里会提示)。</p>
 */
public final class LootPack {

    public static final String NAMESPACE = "moondream";
    public static final String PACK_NAME = "moondream_loot";

    /** {@code BuiltInLootTables.MOON_RESUPLY} → {@code chests/moon_resuply} */
    public static final NamespacedKey RESUPPLY = new NamespacedKey(NAMESPACE, "chests/moon_resuply");
    /** {@code BuiltInLootTables.MOON_LAB} → {@code chests/moon_lab} */
    public static final NamespacedKey LAB = new NamespacedKey(NAMESPACE, "chests/moon_lab");
    /** 原版 {@code chests/end_city_treasure}(末地城宝箱),从 1.13.2 服务端里原样搬来的表。 */
    public static final NamespacedKey END_CITY = new NamespacedKey(NAMESPACE, "chests/end_city_treasure");

    private static final String[] TABLES = {"moon_resuply", "moon_lab", "end_city_treasure"};

    private LootPack() {
    }

    /**
     * 在 {@code <world>/datapacks/moondream_loot} 下写入数据包。重复调用是幂等的。
     *
     * @return 是否写入了新文件
     */
    public static boolean install(Plugin plugin, File worldFolder) {
        if (worldFolder == null) {
            return false;
        }
        final File packDir = new File(new File(worldFolder, "datapacks"), PACK_NAME);
        boolean changed = false;

        final File meta = new File(packDir, "pack.mcmeta");
        if (!meta.isFile()) {
            changed |= write(plugin, meta, "{\n"
                    + "  \"pack\": {\n"
                    + "    \"pack_format\": 15,\n"
                    + "    \"description\": \"MoonDream: the-moon loot tables (chests/moon_resuply, chests/moon_lab)\"\n"
                    + "  }\n"
                    + "}\n");
        }

        for (String table : TABLES) {
            final File target = new File(packDir,
                    "data/" + NAMESPACE + "/loot_tables/chests/" + table + ".json");
            if (!target.isFile()) {
                changed |= copyResource(plugin, "loot/" + table + ".json", target);
            }
        }

        if (changed) {
            plugin.getLogger().info("已写入月球战利品表数据包:" + packDir.getAbsolutePath());
        }
        return changed;
    }

    private static boolean write(Plugin plugin, File target, String content) {
        try {
            ensureParent(target);
            Files.write(target.toPath(), content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return true;
        } catch (IOException ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "写 " + target + " 失败", ex);
            return false;
        }
    }

    private static boolean copyResource(Plugin plugin, String resource, File target) {
        try (InputStream in = plugin.getResource(resource)) {
            if (in == null) {
                plugin.getLogger().warning("插件里没有资源:" + resource);
                return false;
            }
            ensureParent(target);
            Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "写 " + target + " 失败", ex);
            return false;
        }
    }

    private static void ensureParent(File target) throws IOException {
        final File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("建不了目录:" + parent);
        }
    }
}
