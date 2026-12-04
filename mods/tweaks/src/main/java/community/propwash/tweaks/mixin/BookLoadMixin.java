package community.propwash.tweaks.mixin;

import community.propwash.tweaks.BookLimits;
import net.minecraft.core.NonNullList;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Cuts too long books in containers as they load, so old ones go too. See BookLimits. */
@Mixin(ContainerHelper.class)
abstract class BookLoadMixin {
    @Inject(method = "loadAllItems", at = @At("RETURN"))
    private static void tweaks$cutBooks(ValueInput input, NonNullList<ItemStack> items, CallbackInfo ci) {
        items.forEach(BookLimits::clean);
    }
}
