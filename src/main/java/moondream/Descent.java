package moondream;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "轨道进近"的缓降控制。
 *
 * <p>进月球 / 从月球再入时,玩家不是直接落在出生点,而是先在目标上方
 * {@code descent.height}(默认 400)格出现,然后慢慢降下来:</p>
 * <ul>
 *   <li><b>缓降</b>(默认):给 5 分钟缓慢下落,终端速度约 10 格/秒,400 格约 40 秒。
 *       缓慢下落本身免疫摔落伤害。</li>
 *   <li><b>免伤</b>:每 0.5 秒把 {@code fallDistance} 清零,并且摔落伤害事件直接取消 ——
 *       就算玩家把药水效果喝掉/时间到了也不会摔死。</li>
 * </ul>
 *
 * <p>落地(或掉进水里/骑上东西)就结束缓降并撤掉药水效果,免得之后正常跳跃还飘。</p>
 */
public final class Descent implements Listener {

    /** 缓降药水的持续时间:5 分钟,足够 400 格(约 40 秒)并留足余量。 */
    private static final int SLOW_FALL_TICKS = 20 * 300;

    /** 保险丝:超过这个时间还没落地就强制结束(比如被卡在半空)。 */
    private static final int MAX_TICKS = 20 * 360;

    private final MoonDreamPlugin plugin;
    private final Map<UUID, Integer> remaining = new ConcurrentHashMap<UUID, Integer>();
    private BukkitTask task;

    public Descent(MoonDreamPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (this.task != null) {
            return;
        }
        this.task = Bukkit.getScheduler().runTaskTimer(this.plugin, new Runnable() {
            @Override
            public void run() {
                tick();
            }
        }, 20L, 10L);
    }

    public void stop() {
        if (this.task != null) {
            this.task.cancel();
            this.task = null;
        }
        this.remaining.clear();
    }

    public boolean isDescending(Player player) {
        return player != null && this.remaining.containsKey(player.getUniqueId());
    }

    /**
     * 把玩家放到 (x, y, z),开始缓降。
     *
     * @param startY 起始高度(一般是目标地面 + 400)
     */
    public void begin(Player player, World world, double x, double startY, double z,
                      float yaw, float pitch) {
        if (world == null) {
            return;
        }
        final UUID id = player.getUniqueId();
        this.remaining.put(id, MAX_TICKS);

        player.teleport(new Location(world, x, startY, z, yaw, pitch));
        player.setFallDistance(0.0F);

        if (slowFall()) {
            player.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOW_FALLING, SLOW_FALL_TICKS, 0, false, false, true));
        }
    }

    public boolean slowFall() {
        return this.plugin.getConfig().getBoolean("descent.slow-fall", true);
    }

    public int descendingCount() {
        return this.remaining.size();
    }

    public boolean cancelFallDamage() {
        return this.plugin.getConfig().getBoolean("descent.cancel-fall-damage", true);
    }

    private void tick() {
        for (UUID id : new ArrayList<UUID>(this.remaining.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                finish(id, null);
                continue;
            }
            int left = this.remaining.getOrDefault(id, 0) - 10;
            this.remaining.put(id, left);

            player.setFallDistance(0.0F);

            boolean landed = player.isOnGround()
                    || player.isInWater()
                    || player.isInsideVehicle()
                    || player.getLocation().getY() <= player.getWorld().getMinHeight() + 1;
            if (landed || left <= 0) {
                finish(id, player);
            }
        }
    }

    private void finish(UUID id, Player player) {
        this.remaining.remove(id);
        if (player != null) {
            // 落地后撤掉缓降,否则之后每次跳都像在月球上一样飘。
            if (player.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
                player.removePotionEffect(PotionEffectType.SLOW_FALLING);
            }
            player.setFallDistance(0.0F);
        }
    }

    /** 落地那一下的摔落伤害:还在缓降状态里就直接取消(缓降效果的兜底)。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!cancelFallDamage()) {
            return;
        }
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) {
            return;
        }
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        if (this.remaining.containsKey(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }
}
