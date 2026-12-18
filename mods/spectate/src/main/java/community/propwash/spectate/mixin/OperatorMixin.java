package community.propwash.spectate.mixin;

import community.propwash.spectate.DroneCamera;
import de.lardtom.propwash.drone.operator.net.OperatorInputC2S;
import de.lardtom.propwash.network.ServerPayloadContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** What the client of someone watching through DroneCamera sends as "camera operator". */
@Pseudo
@Mixin(targets = "de.lardtom.propwash.drone.operator.OperatorServer", remap = false)
abstract class OperatorMixin {
    @Inject(method = "onInput", at = @At("HEAD"), cancellable = true)
    private static void spectate$watching(OperatorInputC2S input, ServerPayloadContext context, CallbackInfo ci) {
        if (DroneCamera.input(context.player(), input)) {
            ci.cancel();
        }
    }
}
