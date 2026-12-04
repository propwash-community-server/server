package community.propwash.tweaks.mixin;

import community.propwash.tweaks.BookLimits;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No books into shulker boxes (by hand) or bundles. See BookLimits. */
@Mixin(Item.class)
abstract class BookContainerMixin {
    @Inject(method = "canFitInsideContainerItems", at = @At("HEAD"), cancellable = true)
    private void tweaks$noBooks(CallbackInfoReturnable<Boolean> cir) {
        if (BookLimits.isBook((Item) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
