package community.propwash.spectate.mixin;

import community.propwash.spectate.Spectate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The tab list shows spectators grey and in italics: someone using /spectate keeps the game mode they had. */
@Mixin(targets = "net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Entry")
abstract class PlayerInfoEntryMixin {
    @Redirect(method = "<init>(Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;gameMode()Lnet/minecraft/world/level/GameType;"))
    private static GameType spectate$shownMode(ServerPlayer player) {
        return Spectate.shownMode(player);
    }
}
