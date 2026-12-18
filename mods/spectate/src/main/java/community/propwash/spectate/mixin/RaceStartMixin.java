package community.propwash.spectate.mixin;

import community.propwash.spectate.Race;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A race start's countdown, as the pilot is told of it. */
@Pseudo
@Mixin(targets = "de.lardtom.propwash.network.PropwashNet", remap = false)
abstract class RaceStartMixin {
    @Inject(method = "sendToPlayer", at = @At("HEAD"))
    private static void spectate$start(ServerPlayer player, CustomPacketPayload payload, CallbackInfoReturnable<Boolean> cir) {
        Race.sent(player, payload);
    }
}
