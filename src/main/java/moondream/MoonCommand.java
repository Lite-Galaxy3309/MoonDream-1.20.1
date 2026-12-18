package moondream;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** /moondream —— status / where / enter / leave / terrain / reload */
public final class MoonCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUB = Arrays.asList("status", "where", "scan", "enter", "leave",
            "terrain", "reload", "find");

    private final MoonDreamPlugin plugin;

    public MoonCommand(MoonDreamPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            return status(sender);
        }
        String sub = args[0].toLowerCase(java.util.Locale.ROOT);

        if ("status".equals(sub)) {
            return status(sender);
        }
        if ("terrain".equals(sub)) {
            sender.sendMessage("\u00a7b[MoonDream] \u00a77地形引擎: \u00a7f" + plugin.terrainStatus());
            return true;
        }
        if ("where".equals(sub)) {
            return where(sender);
        }
        if ("scan".equals(sub)) {
            if (!sender.hasPermission("moondream.admin")) {
                return deny(sender);
            }
            return scan(sender);
        }
        if ("find".equals(sub)) {
            return find(sender, args);
        }
        if ("reload".equals(sub)) {
            if (!sender.hasPermission("moondream.admin")) {
                return deny(sender);
            }
            plugin.reloadConfig();
            sender.sendMessage("\u00a7b[MoonDream] \u00a77配置已重读。触发高度/虚空线/缓降即时生效;"
                    + "世界名、地形模式这类要重启才生效。");
            return true;
        }
        if ("enter".equals(sub) || "leave".equals(sub)) {
            if (!sender.hasPermission("moondream.admin")) {
                return deny(sender);
            }
            Player target = resolveTarget(sender, args);
            if (target == null) {
                return true;
            }
            if ("enter".equals(sub)) {
                if (plugin.enter(target, true)) {
                    sender.sendMessage("\u00a7b[MoonDream] \u00a77已把 " + target.getName() + " 送进月球。");
                    if (!target.equals(sender) && plugin.sendMessages()) {
                        target.sendMessage("\u00a7b[MoonDream] \u00a77你被送到了月面。");
                    }
                } else {
                    sender.sendMessage("\u00a7c[MoonDream] \u00a77月球世界没建起来,看控制台报错。");
                }
            } else {
                plugin.leave(target, "command");
                sender.sendMessage("\u00a7b[MoonDream] \u00a77已把 " + target.getName() + " 送回。");
            }
            return true;
        }

        sender.sendMessage("\u00a7c用法: /" + label + " <status|enter|leave|terrain|reload>");
        return true;
    }

    private boolean status(CommandSender sender) {
        sender.sendMessage("\u00a7b[MoonDream] \u00a77状态");
        for (String line : plugin.statusLines()) {
            sender.sendMessage("\u00a78\u00b7 \u00a77" + line);
        }
        return true;
    }

    private boolean deny(CommandSender sender) {
        sender.sendMessage("\u00a7c[MoonDream] 需要 moondream.admin 权限。");
        return true;
    }

    /**
     * 诊断用:把"你现在到底在哪个世界、这个世界是谁生成的、脚下是什么方块"打出来。
     *
     * <p>排查"月球里有水"这类问题时,先看这一行就知道是不是真的站在月球世界里。</p>
     */
    private boolean where(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("\u00a7c这个指令要在游戏里用。");
            return true;
        }
        final Player player = (Player) sender;
        final org.bukkit.World world = player.getWorld();
        final org.bukkit.Location location = player.getLocation();
        final int x = location.getBlockX();
        final int y = location.getBlockY();
        final int z = location.getBlockZ();

        sender.sendMessage("\u00a7b[MoonDream] \u00a77你在 \u00a7f" + world.getName()
                + " \u00a78(" + world.getEnvironment() + ")");
        final java.io.File folder = world.getWorldFolder();
        sender.sendMessage("\u00a78\u00b7 \u00a77文件夹: \u00a7f" + folder.getAbsolutePath()
                + "  \u00a77磁盘上存在: " + (folder.isDirectory() ? "\u00a7a是" : "\u00a7c否(只在内存里)")
                + "  \u00a77MoonDream 标记: "
                + (new java.io.File(folder, "moondream-world.txt").isFile() ? "\u00a7a有" : "\u00a7c没有"));
        sender.sendMessage("\u00a78\u00b7 \u00a77生成器: \u00a7f"
                + (world.getGenerator() == null ? "null(原版)" : world.getGenerator().getClass().getSimpleName())
                + "   \u00a77世界高度: \u00a7f" + world.getMinHeight() + ".." + (world.getMaxHeight() - 1));
        sender.sendMessage("\u00a78\u00b7 \u00a77坐标: \u00a7f" + x + ", " + y + ", " + z
                + "   \u00a77在月球世界? \u00a7f" + plugin.isInMoon(player));
        sender.sendMessage("\u00a78\u00b7 \u00a77脚下: \u00a7f" + world.getBlockAt(x, y - 1, z).getType()
                + "   \u00a77脚底那一格: \u00a7f" + world.getBlockAt(x, y, z).getType());
        sender.sendMessage("\u00a78\u00b7 \u00a77该列最高实心方块 y= \u00a7f" + plugin.findSolidGroundY(world, x, z)
                + "   \u00a77最高方块(含水)y= \u00a7f" + world.getHighestBlockYAt(x, z));
        sender.sendMessage("\u00a78\u00b7 \u00a77y=63 那一格: \u00a7f" + world.getBlockAt(x, 63, z).getType());
        return true;
    }

    /**
     * 诊断:把玩家所在区块的方块统计 + 那一列的方块/density 逐层打出来。
     *
     * <p>如果某层真实方块是 WATER 但 density &lt; 0(引擎认为是空气),那水就是<b>别人</b>放的,
     * 不是地形引擎生成的。</p>
     */
    private boolean scan(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("\u00a7c这个指令要在游戏里用。");
            return true;
        }
        final Player player = (Player) sender;
        final org.bukkit.World world = player.getWorld();
        final int x = player.getLocation().getBlockX();
        final int z = player.getLocation().getBlockZ();
        final org.bukkit.Chunk chunk = world.getChunkAt(x >> 4, z >> 4);

        final java.util.Map<String, Integer> counts = new java.util.TreeMap<String, Integer>();
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++) {
                    final String type = chunk.getBlock(lx, y, lz).getType().name();
                    if ("AIR".equals(type)) {
                        continue;
                    }
                    counts.merge(type, 1, Integer::sum);
                }
            }
        }

        sender.sendMessage("\u00a7b[MoonDream] \u00a77区块 \u00a7f" + (x >> 4) + "," + (z >> 4)
                + " \u00a77非空气方块统计:");
        final StringBuilder builder = new StringBuilder();
        for (java.util.Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (builder.length() > 0) {
                builder.append("\u00a78, ");
            }
            builder.append("\u00a7f").append(entry.getKey()).append("\u00a77=").append(entry.getValue());
        }
        sender.sendMessage(builder.length() == 0 ? "\u00a78(全是空气)" : builder.toString());

        sender.sendMessage("\u00a78\u00b7 \u00a77逐层对比(方块 / density):");
        final int playerY = player.getLocation().getBlockY();
        final int from = Math.max(world.getMinHeight(), playerY - 6);
        final int to = Math.min(world.getMaxHeight() - 1, playerY + 2);
        for (int y = from; y <= to; y++) {
            final org.bukkit.Material type = world.getBlockAt(x, y, z).getType();
            final double density = plugin.sampleDensity(x, y, z);
            final String flag;
            if (type == org.bukkit.Material.AIR) {
                flag = density > 0 ? "\u00a7c(引擎说是实心,但实际是空气)" : "";
            } else if (type.isSolid()) {
                flag = density > 0 ? "" : "\u00a7c(引擎说是空气,但实际有方块)";
            } else {
                flag = density > 0 ? "\u00a7c(引擎说是实心,但这里是 " + type + ")" : "\u00a7e(非实心方块:" + type + ")";
            }
            sender.sendMessage("\u00a78  y=" + y + " \u00a7f" + type + " \u00a78density="
                    + (Double.isNaN(density) ? "?" : String.format(java.util.Locale.ROOT, "%.3f", density))
                    + " " + flag);
        }

        // 整列剖面:把连续同类方块压成一行,空腔标出来 —— 这样"一大片空"到底在哪一层一眼可见
        sender.sendMessage("\u00a78\u00b7 \u00a77本列剖面(" + x + "," + z + ",从下往上压缩):");
        int runStart = world.getMinHeight();
        org.bukkit.Material runType = null;
        final java.util.List<String> runs = new java.util.ArrayList<String>();
        for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++) {
            final org.bukkit.Material type = world.getBlockAt(x, y, z).getType();
            if (runType == null) {
                runType = type;
                runStart = y;
            } else if (type != runType) {
                runs.add(formatRun(runStart, y - 1, runType));
                runType = type;
                runStart = y;
            }
        }
        if (runType != null) {
            runs.add(formatRun(runStart, world.getMaxHeight() - 1, runType));
        }
        // 只打前 14 段和后 6 段,免得刷屏
        for (int i = 0; i < runs.size(); i++) {
            if (runs.size() > 20 && i >= 14 && i < runs.size() - 6) {
                if (i == 14) {
                    sender.sendMessage("\u00a78  ... 中间省略 " + (runs.size() - 20) + " 段 ...");
                }
                continue;
            }
            sender.sendMessage("\u00a78  " + runs.get(i));
        }
        return true;
    }

    /* ------------------------------------------------------------ /moondream find */

    /**
     * 在月球维度里定位四种结构:{@code base}(月面基地)、{@code tree}(铜树)、
     * {@code endcity}(末地城)、{@code ancientcity}(远古城市)。
     *
     * <p>不加载区块、不改世界:直接按生成时的随机序列复现判定,地表高度用密度单点直采算。
     * 搜索在异步线程跑,找到后再切回主线程发消息。</p>
     */
    private boolean find(CommandSender sender, String[] args) {
        final String kind = args.length > 1 ? args[1].toLowerCase(java.util.Locale.ROOT) : "base";
        if (!"base".equals(kind) && !"tree".equals(kind) && !"endcity".equals(kind)
                && !"endcity".equals(kind)) {
            sender.sendMessage("\u00a77用法: \u00a7f/moondream find <base|tree|endcity> [半径区块, 默认 32]");
            return true;
        }
        final int radius;
        if (args.length > 2) {
            int parsed;
            try {
                parsed = Integer.parseInt(args[2]);
            } catch (NumberFormatException ex) {
                sender.sendMessage("\u00a7c半径要是数字。");
                return true;
            }
            radius = Math.max(1, Math.min(256, parsed));
        } else {
            radius = 32;
        }

        final org.bukkit.World moon = plugin.moonWorld();
        if (moon == null) {
            sender.sendMessage("\u00a7c月球世界还没准备好。");
            return true;
        }
        final org.bukkit.Location origin;
        if (sender instanceof Player) {
            origin = ((Player) sender).getLocation();
        } else {
            origin = moon.getSpawnLocation();
        }
        final int centerX = origin.getBlockX();
        final int centerZ = origin.getBlockZ();

        sender.sendMessage("\u00a7b[MoonDream] \u00a77正在搜索 \u00a7f" + kind + "\u00a77(半径 "
                + radius + " 区块,中心 " + centerX + "," + centerZ + ")…");

        org.bukkit.Bukkit.getScheduler().runTaskAsynchronously(plugin, new Runnable() {
            @Override
            public void run() {
                final int centerChunkX = centerX >> 4;
                final int centerChunkZ = centerZ >> 4;
                int[] hit = null;
                int hitChunkX = 0;
                int hitChunkZ = 0;

                for (int ring = 0; ring <= radius && hit == null; ring++) {
                    for (int dx = -ring; dx <= ring && hit == null; dx++) {
                        for (int dz = -ring; dz <= ring; dz++) {
                            if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                                continue;
                            }
                            final int chunkX = centerChunkX + dx;
                            final int chunkZ = centerChunkZ + dz;
                            final int[] found = plugin.locate(kind, chunkX, chunkZ);
                            if (found != null) {
                                hit = found;
                                hitChunkX = chunkX;
                                hitChunkZ = chunkZ;
                                break;
                            }
                        }
                    }
                }

                final int[] result = hit;
                final int chunkX = hitChunkX;
                final int chunkZ = hitChunkZ;
                org.bukkit.Bukkit.getScheduler().runTask(plugin, new Runnable() {
                    @Override
                    public void run() {
                        if (result == null) {
                            sender.sendMessage("\u00a77半径 " + radius + " 区块内没找到 " + kind
                                    + "(概率太低,或者地形不满足平整度/高度条件)。可以加大半径再试。");
                            return;
                        }
                        final int x = result[0];
                        final int y = result[1];
                        final int z = result[2];
                        // 立刻排进建造队列:玩家照着坐标传送过去时结构已经在那了
                        plugin.ensureSite(kind, x, y, z);
                        final double distance = Math.sqrt(
                                (double) (x - centerX) * (x - centerX) + (double) (z - centerZ) * (z - centerZ));
                        sender.sendMessage("\u00a7b[MoonDream] \u00a77最近的 \u00a7f" + kind + "\u00a77:"
                                + " \u00a7f" + x + ", " + y + ", " + z
                                + " \u00a78(区块 " + chunkX + "," + chunkZ
                                + ",距离约 " + Math.round(distance) + " 格)");
                        sender.sendMessage("\u00a78  \u00a77传送: \u00a7f/tp " + x + " " + y + " " + z
                                + "   \u00a78或者 \u00a7f/moondream find " + kind + " " + (radius * 2));
                        if ("ancientcity".equals(kind)) {
                            sender.sendMessage("\u00a78  已排队建造:区块加载后会在该坐标地下掏洞并盖出城市"
                                    + "(深度 y=" + y + ",可能要等几秒)。");
                        } else if ("endcity".equals(kind)) {
                            sender.sendMessage("\u00a78  已排队建造:区块加载后几十秒内盖好"
                                    + "(拼装要算几十件,分 tick 写,别急)。");
                        }
                        if (sender instanceof Player) {
                            final Player player = (Player) sender;
                            final double dx = x - player.getLocation().getX();
                            final double dz = z - player.getLocation().getZ();
                            final String direction = Math.abs(dx) >= Math.abs(dz)
                                    ? (dx >= 0 ? "东" : "西") : (dz >= 0 ? "南" : "北");
                            sender.sendMessage("\u00a78  方向: " + direction
                                    + ",实际距离 " + Math.round(Math.sqrt(dx * dx + dz * dz)) + " 格");
                        }
                    }
                });
            }
        });
        return true;
    }

    private static String formatRun(int fromY, int toY, org.bukkit.Material type) {        final int height = toY - fromY + 1;
        final String warn = (type == org.bukkit.Material.AIR && height >= 8) ? " \u00a7c← 空腔 " + height + " 格" : "";
        return "\u00a77y=" + fromY + ".." + toY + "(" + height + "格) \u00a7f" + type + warn;
    }

    private Player resolveTarget(CommandSender sender, String[] args) {
        if (args.length >= 2) {
            Player target = plugin.getServer().getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage("\u00a7c找不到在线玩家:" + args[1]);
            }
            return target;
        }
        if (sender instanceof Player) {
            return (Player) sender;
        }
        sender.sendMessage("\u00a7c控制台要指定玩家名。");
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> out = new ArrayList<String>();
            for (String sub : SUB) {
                if (sub.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))) {
                    out.add(sub);
                }
            }
            return out;
        }
        if (args.length == 2 && "find".equalsIgnoreCase(args[0])) {
            final List<String> out = new ArrayList<String>();
            for (String kind : new String[]{"base", "tree", "endcity"}) {
                if (kind.startsWith(args[1].toLowerCase(java.util.Locale.ROOT))) {
                    out.add(kind);
                }
            }
            return out;
        }
        if (args.length == 2 && ("enter".equalsIgnoreCase(args[0]) || "leave".equalsIgnoreCase(args[0]))) {
            List<String> out = new ArrayList<String>();
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                if (player.getName().toLowerCase(java.util.Locale.ROOT)
                        .startsWith(args[1].toLowerCase(java.util.Locale.ROOT))) {
                    out.add(player.getName());
                }
            }
            return out;
        }
        return Collections.emptyList();
    }
}
