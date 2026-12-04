package community.propwash.tweaks.mixin;

import community.propwash.tweaks.BookLimits;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Cuts too long books in dropped items. See BookLimits. */
@Mixin(ItemEntity.class)
abstract class BookEntityMixin {
    @Inject(method = "setItem", at = @At("HEAD"))
    private void tweaks$cutBooks(ItemStack stack, CallbackInfo ci) {
        BookLimits.clean(stack);
    }
}
