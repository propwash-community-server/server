package community.propwash.spectate.mixin;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.commands.SpectateCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla's /spectate (only for who is in spectator mode already) would merge with ours and keep its permission. */
@Mixin(SpectateCommand.class)
abstract class SpectateCommandMixin {
    @Inject(method = "register", at = @At("HEAD"), cancellable = true)
    private static void spectate$replaced(CommandDispatcher<CommandSourceStack> dispatcher, CallbackInfo ci) {
        ci.cancel();
    }
}
