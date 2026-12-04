package community.propwash.tweaks.mixin;

import community.propwash.tweaks.BookLimits;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Cuts too long books in item frames. See BookLimits. */
@Mixin(ItemFrame.class)
abstract class BookFrameMixin {
    @Inject(method = "setItem(Lnet/minecraft/world/item/ItemStack;Z)V", at = @At("HEAD"))
    private void tweaks$cutBooks(ItemStack stack, boolean updateNeighbours, CallbackInfo ci) {
        BookLimits.clean(stack);
    }
}
