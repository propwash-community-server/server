package community.propwash.spectate;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * To the proxy (mods/crossserver Spectate), over the player's connection: start (they spectate), stop (they're done:
 * back to where they were) or moved (they teleported away from it, and stay there). It doesn't reach the client.
 */
record ProxyMessage(String what) implements CustomPacketPayload {
    static final Type<ProxyMessage> TYPE = new Type<>(Identifier.parse("propwash:spectate"));
    private static final StreamCodec<RegistryFriendlyByteBuf, ProxyMessage> CODEC = StreamCodec.of(
            (buf, message) -> buf.writeUtf(message.what), buf -> new ProxyMessage(buf.readUtf()));

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(TYPE, CODEC);
    }

    static void send(ServerPlayer player, String what) {
        ServerPlayNetworking.send(player, new ProxyMessage(what));
    }

    @Override
    public Type<ProxyMessage> type() {
        return TYPE;
    }
}
