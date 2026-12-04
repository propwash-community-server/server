package community.propwash.tweaks.mixin;

import community.propwash.tweaks.BookLimits;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.FilteredText;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** A written or signed book keeps the pages that fit, and the player is told. See BookLimits. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class BookEditMixin {
    @Shadow
    public ServerPlayer player;

    @ModifyVariable(method = {"updateBookContents", "signBook"}, at = @At("HEAD"), argsOnly = true)
    private List<FilteredText> tweaks$cutPages(List<FilteredText> pages) {
        int kept = BookLimits.fitting(pages.stream().map(page -> page.toString()).toList()).size();
        if (kept == pages.size()) {
            return pages;
        }
        player.sendSystemMessage(Component.literal("That book is too long: only the first " + kept + " pages were kept."));
        return pages.subList(0, kept);
    }
}
