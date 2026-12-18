package community.propwash.spectate.mixin;

import community.propwash.spectate.Spectate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * mods/tweaks' server portals: when the watched player walks into one, only they go. The server commands (/hub,
 * /race, ...) do work: they end the spectating first.
 */
@Pseudo
@Mixin(targets = "community.propwash.tweaks.Portals", remap = false)
abstract class PortalsMixin {
    @Inject(method = "connect", at = @At("HEAD"), cancellable = true)
    private static void spectate$notThePortal(ServerPlayer player, String server, CallbackInfo ci) {
        if (Spectate.watching(player)) {
            ci.cancel();
        }
    }

    @Inject(method = "command", at = @At("HEAD"))
    private static void spectate$commandsDo(CommandSourceStack source, String server, CallbackInfoReturnable<Integer> cir) {
        ServerPlayer player = source.getPlayer();
        if (player != null) {
            Spectate.leaving(player);
        }
    }
}
