package community.propwash.spectate;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Where and how a staff member was when they began spectating. */
record Home(ResourceKey<Level> level, Vec3 pos, float yaw, float pitch, GameType mode, boolean flying) {
    static final Codec<Home> CODEC = RecordCodecBuilder.create(i -> i.group(
            ResourceKey.codec(Registries.DIMENSION).fieldOf("level").forGetter(Home::level),
            Vec3.CODEC.fieldOf("pos").forGetter(Home::pos),
            Codec.FLOAT.fieldOf("yaw").forGetter(Home::yaw),
            Codec.FLOAT.fieldOf("pitch").forGetter(Home::pitch),
            GameType.CODEC.fieldOf("mode").forGetter(Home::mode),
            Codec.BOOL.fieldOf("flying").forGetter(Home::flying)).apply(i, Home::new));

    static Home of(ServerPlayer player) {
        return new Home(player.level().dimension(), player.position(), player.getYRot(), player.getXRot(),
                player.gameMode.getGameModeForPlayer(), player.getAbilities().flying);
    }
}
