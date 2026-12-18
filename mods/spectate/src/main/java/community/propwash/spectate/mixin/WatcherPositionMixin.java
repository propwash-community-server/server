package community.propwash.spectate.mixin;

import community.propwash.spectate.Spectate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * In Propwash's FPV picture a client keeps reporting where its own player last was (a pilot's body stays there); a
 * watcher's follows the camera, and must not be pulled back.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class WatcherPositionMixin {
    @Shadow
    public ServerPlayer player;

    @Inject(method = "handlePlayerPositionChange", at = @At("HEAD"), cancellable = true)
    private void spectate$stayAtTheCamera(double x, double y, double z, float yaw, float pitch, boolean ground, boolean wall, CallbackInfo ci) {
        if (player.getCamera() != player && Spectate.watching(player)) {
            ci.cancel();
        }
    }
}
