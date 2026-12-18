package community.propwash.spectate;

import de.lardtom.propwash.api.PropwashApi;
import de.lardtom.propwash.api.drone.CameraPose;
import de.lardtom.propwash.drone.PilotMode;
import de.lardtom.propwash.drone.QuadcopterEntity;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** The drone someone flies, if Propwash is there. */
final class Fpv {
    private static final boolean PROPWASH = FabricLoader.getInstance().isModLoaded("propwash");

    /** A point and the direction looked in from it. */
    record View(Vec3 eye, Vec3 look) {
    }

    private Fpv() {
    }

    /** What the player sees in their goggles, or null: not flying, or flying by line of sight. */
    static View of(ServerPlayer player) {
        return PROPWASH ? Drones.view(player) : null;
    }

    static boolean piloting(ServerPlayer player) {
        return PROPWASH && Drones.flownBy(player) != null;
    }

    /**
     * Propwash's own picture from the drone they fly FPV, on the watcher's client (DroneCamera): the drone, or null if
     * they don't, or the watcher's client can't or ended it (left).
     */
    static Entity show(ServerPlayer watcher, ServerPlayer target) {
        return PROPWASH ? Drones.show(watcher, target) : null;
    }

    static boolean left(ServerPlayer watcher) {
        return PROPWASH && Drones.left(watcher);
    }

    static void end(ServerPlayer watcher) {
        if (PROPWASH) {
            Drones.end(watcher);
        }
    }

    static void tick(MinecraftServer server) {
        if (PROPWASH) {
            Race.tick(server);
        }
    }

    /** The target's race for the watcher (Race); whether it needs their action bar. */
    static boolean race(ServerPlayer watcher, ServerPlayer target) {
        return PROPWASH && Race.show(watcher, target);
    }

    static void endRace(ServerPlayer watcher) {
        if (PROPWASH) {
            Race.hide(watcher);
        }
    }

    /** Apart, so its classes are only looked for when Propwash is there. */
    private static final class Drones {
        static QuadcopterEntity flownBy(ServerPlayer player) {
            for (Entity entity : PropwashApi.drones().loaded(player.level())) {
                if (entity instanceof QuadcopterEntity drone && drone.pilotMode() != PilotMode.NONE
                        && drone.pilot().filter(player.getUUID()::equals).isPresent()) {
                    return drone;
                }
            }
            return null;
        }

        static Entity show(ServerPlayer watcher, ServerPlayer target) {
            QuadcopterEntity drone = flownBy(target);
            return drone != null && drone.pilotMode() == PilotMode.FPV
                    && DroneCamera.show(watcher, drone, target.getGameProfile().name()) ? drone : null;
        }

        static boolean left(ServerPlayer watcher) {
            return DroneCamera.left(watcher);
        }

        static void end(ServerPlayer watcher) {
            DroneCamera.end(watcher);
        }

        static View view(ServerPlayer player) {
            QuadcopterEntity drone = flownBy(player);
            if (drone == null || drone.pilotMode() != PilotMode.FPV) {
                return null;
            }
            CameraPose pose = PropwashApi.drones().cameraPose(drone).orElse(null);
            return pose == null ? null : new View(pose.eye(), pose.look());
        }
    }
}
