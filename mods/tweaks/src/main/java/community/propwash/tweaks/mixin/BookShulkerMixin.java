package community.propwash.tweaks.mixin;

import community.propwash.tweaks.BookLimits;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No books into shulker boxes by hopper or dropper. See BookLimits. */
@Mixin(ShulkerBoxBlockEntity.class)
abstract class BookShulkerMixin {
    @Inject(method = "canPlaceItemThroughFace", at = @At("HEAD"), cancellable = true)
    private void tweaks$noBooks(int slot, ItemStack stack, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        if (BookLimits.isBook(stack.getItem())) {
            cir.setReturnValue(false);
        }
    }
}
