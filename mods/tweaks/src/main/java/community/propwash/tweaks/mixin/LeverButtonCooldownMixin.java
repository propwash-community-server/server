package community.propwash.tweaks.mixin;

import community.propwash.tweaks.SwitchCooldown;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Levers and buttons share a short cooldown per player (SwitchCooldown). */
@Mixin({LeverBlock.class, ButtonBlock.class})
abstract class LeverButtonCooldownMixin {
    @Inject(method = "useWithoutItem", at = @At("HEAD"), cancellable = true)
    private void tweaks$switchCooldown(BlockState state, Level level, BlockPos pos, Player player,
                                       BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        if (player instanceof ServerPlayer serverPlayer && !SwitchCooldown.tryUse(serverPlayer)) {
            // CONSUME, not FAIL: otherwise the click would go on to place the block in the player's hand.
            cir.setReturnValue(InteractionResult.CONSUME);
        }
    }
}
