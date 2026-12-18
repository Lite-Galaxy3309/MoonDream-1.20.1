package moondream;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.List;

/**
 * 死亡重生 / 进服兜底。
 *
 * <p>进月球只有一条路:在主世界飞到 {@code enter.height}(默认 700)。睡觉不再触发。</p>
 */
public final class DreamListener implements Listener {

    private final MoonDreamPlugin plugin;

    public DreamListener(MoonDreamPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * 死在月球:不回进月球前的落点,直接回主世界的重生点(床/锚,没有就是世界出生点)。
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent event) {
        if (!plugin.getConfig().getBoolean("return.on-death", true)) {
            return;
        }
        final Player player = event.getPlayer();
        if (!plugin.isInMoon(player)) {
            return;
        }
        plugin.consumeReturnPoint(player);
        Location spawn = plugin.overworldRespawn(player);
        if (spawn != null) {
            event.setRespawnLocation(spawn);
        }
    }

    /**
     * 服务器重启/崩溃后玩家可能还停在月球里,但落点记录丢了。
     * 这种情况直接送回主世界出生点,至少不会把人困在月球。
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        final Player player = event.getPlayer();
        if (!plugin.isInMoon(player)) {
            return;
        }
        if (plugin.returnPoint(player) != null) {
            return;
        }
        List<World> worlds = plugin.getServer().getWorlds();
        if (worlds.isEmpty()) {
            return;
        }
        final World main = worlds.get(0);
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (!player.isOnline()) {
                    return;
                }
                player.teleport(main.getSpawnLocation());
                player.setFallDistance(0.0F);
                if (plugin.sendMessages()) {
                    player.sendMessage("\u00a7b[MoonDream] \u00a77你上次停在月球,没有记录到落点,已送回主世界出生点。");
                }
            }
        });
    }
}
