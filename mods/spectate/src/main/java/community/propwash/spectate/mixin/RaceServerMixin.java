package community.propwash.spectate.mixin;

import community.propwash.spectate.Race;
import de.lardtom.propwash.drone.QuadcopterEntity;
import de.lardtom.propwash.race.RacePayloads;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** What the server hears of a pilot's race. */
@Pseudo
@Mixin(targets = "de.lardtom.propwash.race.RaceServer", remap = false)
abstract class RaceServerMixin {
    @Inject(method = "onDroneMoved(Lde/lardtom/propwash/drone/QuadcopterEntity;Lnet/minecraft/server/level/ServerPlayer;"
            + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;J)V", at = @At("HEAD"))
    private static void spectate$moved(QuadcopterEntity drone, ServerPlayer pilot, Vec3 from, Vec3 to, long now, CallbackInfo ci) {
        Race.moved(drone, pilot, to, now);
    }

    @Inject(method = "onHomeReset", at = @At("HEAD"))
    private static void spectate$reset(QuadcopterEntity drone, ServerPlayer pilot, CallbackInfo ci) {
        Race.reset(pilot);
    }

    @Inject(method = "handle", at = @At("HEAD"))
    private static void spectate$report(RacePayloads.RaceReportC2S report, ServerPlayer player, long now,
            CallbackInfoReturnable<?> cir) {
        Race.reported(player, report, now);
    }
}
