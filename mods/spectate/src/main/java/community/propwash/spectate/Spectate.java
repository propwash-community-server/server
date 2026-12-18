package community.propwash.spectate;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.fabricmc.loader.api.FabricLoader;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * /spectate <player>: staff see what that player sees. On foot that's vanilla's spectator camera in the player; flying
 * FPV it's Propwash's own picture from their drone (DroneCamera). /spectate again, sneaking, or Esc in the drone's
 * picture, stops.
 *
 * <p>The staff member's real player has to follow (the server only sends the world around it), so where they were a
 * mannequin stands in for them (Body), and they go back to that exact spot, game mode and all, when they stop. The
 * spot is saved with them until they're back: after a disconnect or a crash they return to it when they join.
 *
 * <p>Someone on another server: the proxy (mods/crossserver Spectate) tells this server to leave the mannequin and the
 * other one to expect them, through the console command spectatefor, and moves them. There they arrive as a spectator
 * ("away": without a mannequin), and stopping asks the proxy to bring them back.
 */
public final class Spectate implements ModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("spectate");
    private static final String PERMISSION = "propwash.spectate";
    /** mods/minigames' tag for players in a round, whose game mode, place and inventory are the round's. */
    private static final String IN_GAME_TAG = "minigames.ingame";
    /** Further than this in a tick is a jump, not to be glided through. */
    private static final double JUMP = 16;

    private static final AttachmentType<Home> HOME =
            AttachmentRegistry.createPersistent(Identifier.fromNamespaceAndPath("spectate", "home"), Home.CODEC);
    private static final Map<UUID, Watch> WATCHES = new HashMap<>();
    /** Set while telling a spectator's own client its real game mode. */
    private static boolean truth;
    /** Mannequins by whose they are: also while that player is on another server. */
    private static final Map<UUID, Body> STANDS = new HashMap<>();
    /** Who the proxy is about to send here to spectate, by name. */
    private static final Map<String, Expected> EXPECTED = new HashMap<>();
    private static final int EXPECTED_TICKS = 600;
    /** After arriving: whatever moves or changes joining players goes first. */
    private static final int WARMUP_TICKS = 10;
    /** How long a target who left may take to show up (here or, through the proxy, on another server). */
    private static final int MISSING_TICKS = 100;
    /** How long the proxy may take to move them before they go back to their spot here. */
    private static final int PROXY_TICKS = 200;

    private record Expected(String target, boolean away, int until) {
    }

    private static final class Watch {
        final ServerPlayer player;
        final Home home;
        UUID target;
        String name;
        /** What they look through: the target, their drone, or a display only they have; null with nothing to see. */
        Entity camera;
        /** The level they followed it to. */
        Level level;
        float yaw;
        /** Came from another server for this: the proxy takes them back, and there's no mannequin here. */
        final boolean away;
        int warmup;
        int missing;
        /** Ticks since the proxy was to move them off this server; 0: it isn't. */
        int going;

        Watch(ServerPlayer player, Home home, boolean away) {
            this.player = player;
            this.home = home;
            this.away = away;
        }
    }

    @Override
    public void onInitialize() {
        ProxyMessage.register();
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
                dispatcher.register(proxyCommand());
                dispatcher.register(Commands.literal("spectate")
                        .requires(source -> permitted(source, PERMISSION))
                        .executes(Spectate::stopCommand)
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests((c, builder) -> SharedSuggestionProvider.suggest(
                                        c.getSource().getServer().getPlayerList().getPlayers().stream()
                                                .filter(p -> p != c.getSource().getPlayer() && visible(p, c.getSource().getPlayer()))
                                                .map(Spectate::name), builder))
                                .executes(Spectate::startCommand)));
        });
        ServerTickEvents.END_SERVER_TICK.register(Spectate::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> arrive(server, handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> disconnected(handler.player));
    }

    private static void disconnected(ServerPlayer player) {
        Watch watch = WATCHES.remove(player.getUUID());
        if (watch != null) {
            Fpv.end(player);
            Fpv.endRace(player);
            // The spot stays saved, for when they join; the mannequin only stays if they're spectating elsewhere.
            if (watch.going == 0) {
                removeStand(player.getUUID());
            }
        }
    }

    /** spectatefor, for the proxy over rcon. It reads the answer: "ok", or else why not. */
    private static LiteralArgumentBuilder<CommandSourceStack> proxyCommand() {
        return Commands.literal("spectatefor")
                .requires(source -> source.getEntity() == null && source.permissions().hasPermission(Permissions.COMMANDS_OWNER))
                // Both are here.
                .then(Commands.literal("start").then(word("staff").then(word("target").executes(c -> answer(c, player(c, "staff"),
                        player -> begin(player, find(c.getSource().getServer(), player, StringArgumentType.getString(c, "target")),
                                StringArgumentType.getString(c, "target")))))))
                // They're about to go to another server to spectate.
                .then(Commands.literal("leave").then(word("staff").executes(c -> answer(c, player(c, "staff"), Spectate::leave))))
                // They're about to arrive to spectate; home: their mannequin is here.
                .then(Commands.literal("expect").then(word("staff").then(word("target")
                        .then(Commands.literal("home").executes(c -> expect(c, false)))
                        .then(Commands.literal("away").executes(c -> expect(c, true))))))
                .then(Commands.literal("stop").then(word("staff").executes(c -> {
                    EXPECTED.remove(StringArgumentType.getString(c, "staff").toLowerCase(Locale.ROOT));
                    return answer(c, player(c, "staff"), player -> {
                        if (!watching(player)) {
                            return "You aren't spectating.";
                        }
                        stop(player);
                        return null;
                    });
                })))
                // They won't be back for their spot.
                .then(Commands.literal("forget").then(Commands.argument("id", UuidArgument.uuid()).executes(c -> {
                    removeStand(UuidArgument.getUuid(c, "id"));
                    c.getSource().sendSuccess(() -> Component.literal("ok"), false);
                    return 1;
                })));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> word(String name) {
        return Commands.argument(name, StringArgumentType.word());
    }

    private static ServerPlayer player(CommandContext<CommandSourceStack> c, String argument) {
        return c.getSource().getServer().getPlayerList().getPlayerByName(StringArgumentType.getString(c, argument));
    }

    private static int answer(CommandContext<CommandSourceStack> c, ServerPlayer player, Function<ServerPlayer, String> action) {
        String problem = player == null ? "You're not on this server." : action.apply(player);
        c.getSource().sendSuccess(() -> Component.literal(problem == null ? "ok" : problem), false);
        return problem == null ? 1 : 0;
    }

    private static int expect(CommandContext<CommandSourceStack> c, boolean away) {
        int now = c.getSource().getServer().getTickCount();
        EXPECTED.values().removeIf(expected -> expected.until < now);
        EXPECTED.put(StringArgumentType.getString(c, "staff").toLowerCase(Locale.ROOT),
                new Expected(StringArgumentType.getString(c, "target"), away, now + EXPECTED_TICKS));
        c.getSource().sendSuccess(() -> Component.literal("ok"), false);
        return 1;
    }

    /** The proxy sent them here to spectate: a spectator before anyone is told about them. */
    private static void arrive(MinecraftServer server, ServerPlayer player) {
        Expected expected = EXPECTED.remove(name(player).toLowerCase(Locale.ROOT));
        if (expected == null || expected.until < server.getTickCount()) {
            return;
        }
        Home home = player.getAttached(HOME);
        if (home == null) {
            home = Home.of(player);
            player.setAttached(HOME, home);
        }
        Watch watch = new Watch(player, home, expected.away);
        watch.name = expected.target;
        watch.warmup = WARMUP_TICKS;
        WATCHES.put(player.getUUID(), watch);
        player.setGameMode(GameType.SPECTATOR);
        LOG.info("{} arrived to spectate {}", name(player), expected.target);
    }

    private static int stopCommand(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        if (!watching(player)) {
            c.getSource().sendFailure(Component.literal("Usage: /spectate <player>, then /spectate or sneak to stop."));
            return 0;
        }
        stop(player);
        return 1;
    }

    private static int startCommand(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        String name = StringArgumentType.getString(c, "player");
        String problem = begin(player, find(c.getSource().getServer(), player, name), name);
        if (problem != null) {
            c.getSource().sendFailure(Component.literal(problem));
            return 0;
        }
        return 1;
    }

    /** The player by that name, or null: not here, or not for the viewer to know. */
    private static ServerPlayer find(MinecraftServer server, ServerPlayer viewer, String name) {
        ServerPlayer target = server.getPlayerList().getPlayerByName(name);
        return target != null && visible(target, viewer) ? target : null;
    }

    /** Looks through the target. Returns why not, or null. */
    private static String begin(ServerPlayer player, ServerPlayer target, String name) {
        String problem = target == null ? name + " isn't on this server."
                : target == player ? "That's you."
                : watching(target) ? name(target) + " is spectating someone."
                : busy(player);
        if (problem != null) {
            return problem;
        }
        LOG.info("{} spectates {}", name(player), name(target));
        Watch watch = watch(player);
        watch.going = 0;
        follow(watch, target);
        ProxyMessage.send(player, "start");
        return null;
    }

    /** About to go to another server for it: the mannequin takes over. */
    private static String leave(ServerPlayer player) {
        String problem = busy(player);
        if (problem != null) {
            return problem;
        }
        Watch watch = watch(player);
        release(watch);
        watch.going = 1;
        return null;
    }

    /** Why they can't start spectating, or null. */
    private static String busy(ServerPlayer player) {
        return watching(player) ? null
                : !player.isAlive() ? "Respawn first."
                : player.entityTags().contains(IN_GAME_TAG) ? "Leave the minigame first."
                : Fpv.piloting(player) ? "Stop flying your drone first."
                : player.getCamera() != player ? "You're already looking through something else."
                : null;
    }

    /** Their watch; a new one leaves their spot: a spectator from now on, with the mannequin there. */
    private static Watch watch(ServerPlayer player) {
        Watch watch = WATCHES.get(player.getUUID());
        if (watch == null) {
            watch = new Watch(player, Home.of(player), false);
            player.setAttached(HOME, watch.home);
            WATCHES.put(player.getUUID(), watch);
            player.closeContainer();
            Body body = Body.of(player, player.level(), watch.home);
            player.setGameMode(GameType.SPECTATOR);
            tellTruth(player);
            if (watch.home.mode() != GameType.SPECTATOR) {
                STANDS.put(player.getUUID(), body);
                body.hidden = vanished(player);
                if (!body.hidden) {
                    player.level().addFreshEntity(body);
                }
            }
        }
        return watch;
    }

    private static void follow(Watch watch, ServerPlayer target) {
        watch.target = target.getUUID();
        watch.name = name(target);
        watch.missing = 0;
        look(watch, target);
        watch.player.sendSystemMessage(gray("Spectating " + watch.name + ". Sneak or /spectate to stop."));
    }

    public static boolean watching(Entity entity) {
        return WATCHES.containsKey(entity.getUUID());
    }

    /** Back to where they were, through the proxy if that's on another server. Nothing if they aren't spectating. */
    public static void stop(ServerPlayer player) {
        Watch watch = WATCHES.get(player.getUUID());
        if (watch == null || watch.away && watch.going > 0) {
            return;
        }
        player.sendOverlayMessage(Component.empty());
        ProxyMessage.send(player, "stop");
        if (watch.away) {
            release(watch);
            watch.going = 1;
        } else {
            end(watch, watch.home.mode());
        }
    }

    /** A server command (/hub, /race, ...) while spectating: no longer, so that it isn't held back like a portal. */
    public static void leaving(ServerPlayer player) {
        Watch watch = WATCHES.get(player.getUUID());
        if (watch != null && !watch.away) {
            stop(player);
        } else if (watch != null) {
            WATCHES.remove(player.getUUID()); // the proxy sees where they go
            release(watch);
        }
    }

    /** To their spot on this server. */
    private static void end(Watch watch, GameType mode) {
        WATCHES.remove(watch.player.getUUID());
        release(watch);
        back(watch.player, watch.home, mode);
    }

    /** The game mode others' tab lists show. */
    public static GameType shownMode(ServerPlayer player) {
        Watch watch = truth ? null : WATCHES.get(player.getUUID());
        return watch == null ? player.gameMode() : watch.home.mode();
    }

    private static void tick(MinecraftServer server) {
        Fpv.tick(server);
        for (Watch watch : List.copyOf(WATCHES.values())) {
            tick(server, watch);
        }
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            // Disconnected while spectating, and back; after the hub's move to its spawn, minigames' lobby, ...
            Home home = player.getAttached(HOME);
            if (home != null && !watching(player) && player.tickCount >= WARMUP_TICKS) {
                back(player, home, home.mode());
            }
        }
        if (server.getTickCount() % 20 == 0) {
            STANDS.replaceAll((id, body) -> stand(server, id, body));
        }
    }

    private static void tick(MinecraftServer server, Watch watch) {
        ServerPlayer player = watch.player;
        ServerPlayer now = server.getPlayerList().getPlayer(player.getUUID());
        if (now != player) {
            // Gone, or after /kill respawned as a new player without the spot.
            disconnected(player);
            if (now != null) {
                removeStand(player.getUUID());
                now.setGameMode(watch.home.mode());
                ProxyMessage.send(now, "moved");
            }
            return;
        }
        if (!player.isAlive()) {
            return;
        }
        if (watch.going > 0) {
            if (++watch.going > PROXY_TICKS) {
                player.sendSystemMessage(gray("Couldn't move you to the other server."));
                ProxyMessage.send(player, "moved");
                end(watch, watch.home.mode());
            }
            return;
        }
        if (watch.warmup > 0) {
            if (!player.isSpectator()) {
                player.setGameMode(GameType.SPECTATOR); // minigames' lobby, ...
            }
            tellTruth(player);
            watch.warmup--;
            return;
        }
        if (!player.isSpectator()) {
            // /gamemode: what they chose, back at their spot.
            GameType chosen = player.gameMode.getGameModeForPlayer();
            if (watch.away) {
                stop(player);
            } else {
                ProxyMessage.send(player, "stop");
                end(watch, chosen);
            }
            return;
        }
        boolean sneaking = player.getLastClientInput().shift();
        if (watch.camera != null && watch.camera.isAlive() && player.getCamera() == player) {
            // Vanilla let go of the camera: sneaking, a teleport, or the target went to another level (vanilla
            // takes spectators along, then lets go).
            boolean left = watch.camera.level() != watch.level;
            boolean away = !left && (player.level() != watch.level || player.position().distanceTo(watch.camera.position()) > JUMP);
            if (away && !sneaking) {
                // Teleported (/tp, /spawn, ...): they stay there.
                WATCHES.remove(player.getUUID());
                Fpv.end(player);
                Fpv.endRace(player);
                use(watch, null);
                removeStand(player.getUUID());
                player.removeAttached(HOME);
                player.setGameMode(watch.home.mode());
                ProxyMessage.send(player, "moved");
                return;
            }
            if (sneaking || !left) {
                stop(player);
                return;
            }
        }
        if (sneaking || Fpv.left(player)) {
            stop(player);
            return;
        }
        ServerPlayer target = find(server, player, watch.name);
        if (target == null || target == player) {
            // Gone to another server, where the proxy takes us too, or not here yet.
            if (watch.camera != null) {
                release(watch);
            }
            if (++watch.missing > MISSING_TICKS) {
                player.sendSystemMessage(gray(watch.name + " left."));
                stop(player);
            }
            return;
        }
        if (watch.target == null) {
            follow(watch, target); // just arrived
        }
        watch.missing = 0;
        look(watch, target);
        boolean busy = inRun(player);
        if (busy) {
            Fpv.endRace(player);
        } else {
            busy = Fpv.race(player, target);
        }
        int tick = server.getTickCount();
        if (tick % 20 == 0) {
            tellTruth(player);
            if (!busy) {
                player.sendOverlayMessage(gray("Spectating ").append(Component.literal(watch.name).withStyle(ChatFormatting.AQUA))
                        .append(gray(watch.camera instanceof ServerPlayer ? " | sneak to stop" : " | Esc or sneak to stop")));
            }
        }
        if (tick % 10 == 0 && watch.camera != null) {
            // A client ignores a camera it doesn't have (yet): the target appears a moment after arriving there.
            player.connection.send(new ClientboundSetCameraPacket(watch.camera));
        }
    }

    /** The minigames mod shows them the score of the endless run they look on at, also in their action bar. */
    private static boolean inRun(ServerPlayer player) {
        return FabricLoader.getInstance().getObjectShare().get("minigames:watching") instanceof Set<?> watching
                && watching.contains(player.getUUID());
    }

    /** The camera to what the target sees now. */
    private static void look(Watch watch, ServerPlayer target) {
        ServerPlayer player = watch.player;
        if (!target.isAlive()) {
            Fpv.end(player);
            if (watch.camera != null) {
                player.setCamera(player);
                use(watch, null);
            }
            return;
        }
        Entity drone = Fpv.show(player, target);
        if (drone != null) {
            if (player.getCamera() == drone && player.level() != drone.level()) {
                player.setCamera(player);
            }
            if (player.getCamera() != drone) {
                // Next to it, so their client gets the drone; its Propwash does the rest.
                player.setCamera(drone);
            }
            use(watch, drone);
            return;
        }
        if (Fpv.left(player)) {
            return; // tick ends it
        }
        Fpv.end(player);
        Fpv.View view = Fpv.of(target);
        if (view == null && target.isSpectator()) {
            // Spectators aren't sent to anyone, so there's no one to look through.
            view = new Fpv.View(target.getEyePosition(), target.getLookAngle());
        }
        if (view == null) {
            if (player.getCamera() == target && player.level() != target.level()) {
                player.setCamera(player); // setCamera only goes along to another level for a new camera
            }
            if (player.getCamera() != target) {
                player.setCamera(target);
            }
            use(watch, target);
            return;
        }
        Vec3 at = view.eye();
        double flat = Math.hypot(view.look().x, view.look().z);
        if (flat > 0.02) {
            watch.yaw = (float) Math.toDegrees(Math.atan2(-view.look().x, view.look().z));
        }
        float pitch = (float) Math.toDegrees(-Math.atan2(view.look().y, flat));
        ServerLevel level = target.level();
        Entity camera = watch.camera;
        if (!(camera instanceof Display) || camera.level() != level || player.level() != level
                || camera.position().distanceTo(at) > JUMP) {
            camera = display(level);
            camera.snapTo(at.x, at.y, at.z, watch.yaw, pitch);
            // Into the level first: a client changing level forgets the entities it had.
            player.teleportTo(level, at.x, at.y, at.z, Set.of(), watch.yaw, pitch, false);
            player.connection.send(new ClientboundAddEntityPacket(camera, 0, camera.blockPosition()));
            var data = camera.getEntityData().getNonDefaultValues();
            if (data != null) {
                player.connection.send(new ClientboundSetEntityDataPacket(camera.getId(), data));
            }
            player.setCamera(camera);
            use(watch, camera);
            return;
        }
        camera.snapTo(at.x, at.y, at.z, watch.yaw, pitch);
        player.connection.send(ClientboundEntityPositionSyncPacket.of(camera));
        if (player.getCamera() != camera) {
            player.setCamera(camera); // a click on someone looks through them
        }
    }

    private static void release(Watch watch) {
        Fpv.end(watch.player);
        Fpv.endRace(watch.player);
        watch.player.setCamera(watch.player);
        use(watch, null);
    }

    /** The new camera; the old one, if it was a display, goes from their client. */
    private static void use(Watch watch, Entity camera) {
        Entity old = watch.camera;
        watch.camera = camera;
        watch.level = watch.player.level();
        if (old != camera && old instanceof Display) {
            watch.player.connection.send(new ClientboundRemoveEntitiesPacket(old.getId()));
        }
    }

    private static Entity display(ServerLevel level) {
        CompoundTag nbt = new CompoundTag();
        nbt.putInt("teleport_duration", 2);
        return EntityType.create(EntityTypes.ITEM_DISPLAY,
                TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), nbt), level, EntitySpawnReason.COMMAND).orElseThrow();
    }

    private static void back(ServerPlayer player, Home home, GameType mode) {
        player.removeAttached(HOME);
        removeStand(player.getUUID());
        ServerLevel level = player.level().getServer().getLevel(home.level());
        if (level != null) {
            player.teleportTo(level, home.pos().x, home.pos().y, home.pos().z, Set.of(), home.yaw(), home.pitch(), true);
        }
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        player.setGameMode(mode);
        if (!player.isSpectator() && player.getAbilities().mayfly && player.getAbilities().flying != home.flying()) {
            player.getAbilities().flying = home.flying();
            player.onUpdateAbilities();
        }
    }

    /** The mannequin: there while its chunk is loaded, and only if others may see whose it is. */
    private static Body stand(MinecraftServer server, UUID id, Body body) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            body.hidden = vanished(player); // on another server: as it was when they left
        }
        if (body.hidden) {
            body.discard();
            return body;
        }
        ServerLevel level = (ServerLevel) body.level();
        if (!body.isRemoved() && level.getEntity(body.getId()) == body || !level.isPositionEntityTicking(body.blockPosition())) {
            return body;
        }
        Body again = body.again();
        level.addFreshEntity(again);
        return again;
    }

    private static void removeStand(UUID id) {
        Body body = STANDS.remove(id);
        if (body != null) {
            body.discard();
        }
    }

    /** Their own client takes its game mode from the tab list too, where others are told the one they had. */
    private static void tellTruth(ServerPlayer player) {
        truth = true;
        try {
            player.connection.send(new ClientboundPlayerInfoUpdatePacket(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE, player));
        } finally {
            truth = false;
        }
    }

    private static String name(ServerPlayer player) {
        return player.getGameProfile().name();
    }

    private static net.minecraft.network.chat.MutableComponent gray(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    private static final MethodHandle PERMISSION_CHECK = find("me.lucko.fabric.api.permissions.v0.Permissions", "check",
            MethodType.methodType(boolean.class, SharedSuggestionProvider.class, String.class, boolean.class));
    private static final MethodHandle IS_VANISHED = find("me.drex.vanish.api.VanishAPI", "isVanished",
            MethodType.methodType(boolean.class, Entity.class));
    private static final MethodHandle CAN_SEE = find("me.drex.vanish.api.VanishAPI", "canSeePlayer",
            MethodType.methodType(boolean.class, ServerPlayer.class, ServerPlayer.class));

    /** A static method of a mod that may not be there (null). */
    private static MethodHandle find(String owner, String method, MethodType type) {
        try {
            return MethodHandles.publicLookup().findStatic(Class.forName(owner), method, type);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    /** Without a permissions mod: ops (level 2). */
    private static boolean permitted(CommandSourceStack source, String permission) {
        if (PERMISSION_CHECK == null) {
            return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
        }
        try {
            return (boolean) PERMISSION_CHECK.invokeExact((SharedSuggestionProvider) source, permission, false);
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean vanished(ServerPlayer player) {
        try {
            return IS_VANISHED != null && (boolean) IS_VANISHED.invokeExact((Entity) player);
        } catch (Throwable e) {
            return false;
        }
    }

    /** Whether viewer may know player is here (Vanish). */
    private static boolean visible(ServerPlayer player, ServerPlayer viewer) {
        try {
            return CAN_SEE == null || viewer == null || (boolean) CAN_SEE.invokeExact(player, viewer);
        } catch (Throwable e) {
            return true;
        }
    }
}
