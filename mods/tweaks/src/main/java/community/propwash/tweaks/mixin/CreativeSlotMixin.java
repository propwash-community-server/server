package community.propwash.tweaks.mixin;

import community.propwash.tweaks.CreativeItems;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cleans what a creative player puts in their inventory (CreativeItems) before the server takes it,
 * except for players tagged propwash.exempt (admins: /exempt). After the switch
 * to the server thread, so it runs once.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class CreativeSlotMixin {
    @Unique
    private static final Logger TWEAKS$LOG = LoggerFactory.getLogger("tweaks");

    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleSetCreativeModeSlot", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V"))
    private void tweaks$cleanCreativeItem(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        if (player.entityTags().contains("propwash.exempt")) {
            return;
        }
        ItemStack stack = packet.itemStack();
        String before = stack.isEmpty() ? null : stack.toString() + stack.getComponentsPatch();
        if (CreativeItems.clean(stack)) {
            TWEAKS$LOG.info("Cleaned a creative item from {}: {}", player.getPlainTextName(), before);
            player.sendOverlayMessage(Component.literal("Modified item data removed from ").withStyle(ChatFormatting.GRAY)
                    .append(stack.getHoverName().copy().withStyle(ChatFormatting.WHITE)));
        }
    }
}
