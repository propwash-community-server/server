package community.propwash.spectate;

import de.lardtom.propwash.content.ContentIds;
import de.lardtom.propwash.drone.QuadcopterEntity;
import de.lardtom.propwash.drone.operator.OperatorChannel;
import de.lardtom.propwash.drone.operator.net.OperatorInputC2S;
import de.lardtom.propwash.drone.operator.net.OperatorRoleS2C;
import de.lardtom.propwash.network.PropwashNet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Propwash's own FPV picture on a watcher's client: the drone's lens with its tilt, roll and field of view, smooth, and
 * first person whatever their F5 view is. F7 only starts from the client and wants goggles, but the camera operator's
 * view (Propwash's two-person drones) starts when the server says so. They're told they're the operator without being
 * made it, so the pilot hears nothing and the sticks they send are ignored.
 *
 * <p>Their client shows "NO GOGGLES" instead of the picture unless it thinks they wear some, so it alone is told they
 * wear the pilot's; their inventory here isn't touched, and it's told the truth again afterwards.
 *
 * <p>In that view the client keeps the movement keys to itself (no sneaking to leave): Esc or a right click ends it.
 */
public final class DroneCamera {
    /** Their client sends its sticks every tick while it shows the picture; this long without, it's told again. */
    private static final int SILENT = 100;
    /** Further than this in a tick the client may lose the drone for a moment, and give up the view. */
    private static final double JUMP = 16;
    private static final int AFTER_JUMP = 40;
    /** How often their client is told of the goggles: changing level gives it the real inventory again. */
    private static final int GOGGLES_TICKS = 10;
    private static final int HEAD = EquipmentSlot.HEAD.getIndex(Inventory.INVENTORY_SIZE);

    private static final Map<UUID, Feed> FEEDS = new HashMap<>();

    private static final class Feed {
        QuadcopterEntity drone;
        String name;
        Vec3 at;
        /** Ticks since their client was told or showed it, and since the drone jumped. */
        int silent;
        int steady = AFTER_JUMP;
        boolean left;
        int ticks;
    }

    private DroneCamera() {
    }

    /** Every tick they should see it: false if they ended it, or their Propwash can't. */
    static boolean show(ServerPlayer watcher, QuadcopterEntity drone, String pilot) {
        if (!PropwashNet.canSend(watcher, OperatorRoleS2C.TYPE)) {
            return false;
        }
        Feed feed = FEEDS.computeIfAbsent(watcher.getUUID(), id -> new Feed());
        if (feed.left) {
            return false;
        }
        Vec3 at = drone.position();
        boolean fresh = feed.drone != drone;
        feed.steady = !fresh && at.distanceTo(feed.at) > JUMP ? 0 : feed.steady + 1;
        feed.at = at;
        if (fresh || feed.ticks++ % GOGGLES_TICKS == 0) {
            head(watcher, goggles(drone)); // before the view starts
        }
        if (fresh || ++feed.silent > SILENT) {
            feed.drone = drone;
            feed.name = pilot + " (view only)";
            tell(watcher, feed, OperatorRoleS2C.Role.OPERATOR);
        }
        return true;
    }

    /** Whether they ended it themselves; until end(). */
    static boolean left(ServerPlayer watcher) {
        Feed feed = FEEDS.get(watcher.getUUID());
        return feed != null && feed.left;
    }

    static void end(ServerPlayer watcher) {
        Feed feed = FEEDS.remove(watcher.getUUID());
        if (feed != null && !feed.left) {
            tell(watcher, feed, OperatorRoleS2C.Role.NONE);
        }
        if (feed != null) {
            head(watcher, watcher.getItemBySlot(EquipmentSlot.HEAD));
        }
    }

    /** From the watcher's client (OperatorMixin): true if it was about this picture. */
    public static boolean input(ServerPlayer watcher, OperatorInputC2S input) {
        Feed feed = FEEDS.get(watcher.getUUID());
        if (feed == null) {
            return false;
        }
        if (feed.drone.getId() != input.entityId()) {
            return true; // still about the one before
        }
        feed.silent = 0;
        if (OperatorChannel.leaves(input.bits()) && feed.drone.isAlive()) {
            if (feed.steady < AFTER_JUMP) {
                tell(watcher, feed, OperatorRoleS2C.Role.OPERATOR);
            } else {
                feed.left = true;
            }
        }
        return true;
    }

    /** The pilot's, for the same picture; else ones that receive any drone. */
    private static ItemStack goggles(QuadcopterEntity drone) {
        ItemStack worn = drone.pilot().map(drone.level()::getPlayerByUUID).map(ContentIds::wornGoggles).orElse(ItemStack.EMPTY);
        return !worn.isEmpty() ? worn : ContentIds.item(ContentIds.GOGGLES_CREATIVE).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    private static void head(ServerPlayer watcher, ItemStack shown) {
        watcher.connection.send(new ClientboundSetPlayerInventoryPacket(HEAD, shown.copy()));
    }

    private static void tell(ServerPlayer watcher, Feed feed, OperatorRoleS2C.Role role) {
        feed.silent = 0;
        PropwashNet.sendToPlayer(watcher, new OperatorRoleS2C(feed.drone.getId(), feed.drone.getUUID(), role, feed.name));
    }
}
