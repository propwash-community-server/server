package community.propwash.tweaks;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;

/**
 * One lever or button use per player every 0.1 seconds (2 ticks). Counted in server ticks, not clock
 * time: while a big redstone update holds up the server, the player's clicks pile up and then all run
 * in one tick, each holding it up again, until the watchdog kills the server (plots, 2026-11-24).
 */
public final class SwitchCooldown {
    private static final int TICKS = 2;
    private static final Map<ServerPlayer, Integer> LAST_USE = new WeakHashMap<>();

    private SwitchCooldown() {
    }

    /** Whether the player may use a lever or button now; starts the cooldown if so. Server thread only. */
    public static boolean tryUse(ServerPlayer player) {
        int now = player.level().getServer().getTickCount();
        Integer last = LAST_USE.get(player);
        if (last != null && now - last < TICKS) {
            return false;
        }
        LAST_USE.put(player, now);
        return true;
    }
}
