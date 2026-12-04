package community.propwash.tweaks.mixin;

import community.propwash.tweaks.BookLimits;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Cuts too long books before a menu sends its items (every tick, and on opening). See BookLimits. */
@Mixin(AbstractContainerMenu.class)
abstract class BookMenuMixin {
    @Inject(method = {"broadcastChanges", "broadcastFullState", "sendAllDataToRemote"}, at = @At("HEAD"))
    private void tweaks$cutBooks(CallbackInfo ci) {
        BookLimits.clean((AbstractContainerMenu) (Object) this);
    }
}
