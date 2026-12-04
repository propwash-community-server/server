package community.propwash.tweaks.mixin;

import community.propwash.tweaks.BookLimits;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Cuts too long books in decorated pots as they load. See BookLimits. */
@Mixin(DecoratedPotBlockEntity.class)
abstract class BookPotMixin {
    @Shadow
    private ItemStack item;

    @Inject(method = "loadAdditional", at = @At("RETURN"))
    private void tweaks$cutBooks(ValueInput input, CallbackInfo ci) {
        BookLimits.clean(item);
    }
}
