package community.propwash.tweaks;

import com.mojang.brigadier.CommandDispatcher;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.MetaNode;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * /small (propwash.small.use) makes the player 0.25 of their size, /big (propwash.big.use) 3 times it.
 * One turn lasts a minute, and a new one can start five minutes after the last one started, the same
 * for both commands. During a turn the other command swaps size (the turn still ends on time) and the
 * same command ends it early (the cooldown still counts from its start).
 *
 * The turn (size and start) is LuckPerms meta propwash-resize, which every server shares: leaving,
 * switching server or a restart doesn't reset the cooldown, and a player who arrives with time left
 * gets their size back for the rest of the minute. Without LuckPerms it's kept only on this server.
 *
 * propwash.small.bypass / propwash.big.bypass (staff): no cooldown and no time limit, the command
 * toggles; nothing is saved, so leaving or switching server makes them normal.
 *
 * The size itself is a transient scale modifier (not saved with the player).
 *
 * Not propwash.small for the plain one: LuckPerms (Sponge-style implicit wildcards) would give
 * propwash.small.bypass with it.
 */
final class Resize {
    private static final long DURATION_MS = 60_000;
    private static final long COOLDOWN_MS = 5 * 60_000;
    private static final String META = "propwash-resize";
    private static final boolean LUCKPERMS = FabricLoader.getInstance().isModLoaded("luckperms");

    enum Size {
        SMALL("small", 0.25, "small"),
        BIG("big", 3.0, "big");

        final String command;
        final String permission;
        final String bypass;
        final String word;
        final Identifier modifier;
        /** Multiplies the scale by 1 + amount. */
        final double amount;

        Size(String command, double scale, String word) {
            this.command = command;
            this.permission = "propwash." + command + ".use";
            this.bypass = "propwash." + command + ".bypass";
            this.word = word;
            this.modifier = Identifier.fromNamespaceAndPath("tweaks", command);
            this.amount = scale - 1;
        }

        static Size of(String name) {
            for (Size size : values()) {
                if (size.command.equals(name)) {
                    return size;
                }
            }
            return null;
        }
    }

    /** A player's last turn: its size (null once ended early) and when it started. */
    record Turn(Size size, long start) {
        boolean running(long now) {
            return size != null && now < start + DURATION_MS;
        }

        String encode() {
            return (size == null ? "none" : size.command) + ":" + start;
        }

        static Turn decode(String value) {
            if (value == null) {
                return null;
            }
            int colon = value.indexOf(':');
            try {
                return colon < 0 ? null : new Turn(Size.of(value.substring(0, colon)), Long.parseLong(value.substring(colon + 1)));
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    /** Each player's last turn, from LuckPerms when they join; kept after they leave (no LuckPerms: the only copy). */
    private static final Map<UUID, Turn> turns = new ConcurrentHashMap<>();
    /** When each resized player goes back to normal; absent for bypass players (no time limit). */
    private static final Map<UUID, Long> normalAt = new ConcurrentHashMap<>();

    private Resize() {
    }

    static void init() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (normalAt.isEmpty() || server.getTickCount() % 10 != 0) {
                return;
            }
            long now = System.currentTimeMillis();
            normalAt.entrySet().removeIf(entry -> {
                if (entry.getValue() > now) {
                    return false;
                }
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                if (player != null && reset(player)) {
                    player.sendSystemMessage(Component.literal("You're back to normal size.").withStyle(ChatFormatting.GRAY));
                }
                return true;
            });
        });
        // Arriving (a new login, from another server, after a restart): the saved turn, and its size if it's still running.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.getPlayer();
            UUID id = player.getUUID();
            if (LUCKPERMS) {
                Turn saved = Turn.decode(Lp.meta(player));
                if (saved != null) {
                    turns.put(id, saved);
                } else {
                    turns.remove(id);
                }
            }
            Turn turn = turns.get(id);
            long now = System.currentTimeMillis();
            if (turn != null && turn.running(now)) {
                reset(player);
                apply(player, turn.size());
                normalAt.put(id, turn.start() + DURATION_MS);
            }
        });
        // A respawned player is a new entity: keep their size.
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            Size size = current(oldPlayer);
            if (size != null) {
                apply(newPlayer, size);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> normalAt.remove(handler.getPlayer().getUUID()));
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        for (Size size : Size.values()) {
            dispatcher.register(Commands.literal(size.command)
                    .requires(source -> Tweaks.permitted(source, size.permission) || Tweaks.permitted(source, size.bypass))
                    .executes(context -> run(context.getSource(), size)));
        }
    }

    private static int run(CommandSourceStack source, Size size) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        UUID id = player.getUUID();
        Size current = current(player);
        if (Tweaks.permitted(source, size.bypass)) {
            reset(player);
            normalAt.remove(id);
            if (current == size) {
                source.sendSuccess(() -> Component.literal("You're back to normal size."), false);
            } else {
                apply(player, size);
                source.sendSuccess(() -> Component.literal("You're " + size.word + "! /" + size.command + " again to go back."), false);
            }
            return 1;
        }

        long now = System.currentTimeMillis();
        Turn turn = turns.get(id);
        if (current == size) {
            // Ending a turn early; its start still counts for the cooldown.
            reset(player);
            normalAt.remove(id);
            if (turn != null) {
                save(player, new Turn(null, turn.start()));
            }
            source.sendSuccess(() -> Component.literal("You're back to normal size."), false);
            return 1;
        }
        if (turn != null && turn.running(now)) {
            // Swapping size during a turn: same end, same cooldown.
            reset(player);
            apply(player, size);
            save(player, new Turn(size, turn.start()));
            normalAt.put(id, turn.start() + DURATION_MS);
            long left = (turn.start() + DURATION_MS - now + 999) / 1000;
            source.sendSuccess(() -> Component.literal("You're " + size.word + " for the rest of your minute (" + left + " s)."), false);
            return 1;
        }
        if (turn != null && now - turn.start() < COOLDOWN_MS) {
            long left = (COOLDOWN_MS - (now - turn.start()) + 999) / 1000;
            source.sendFailure(Component.literal("You can change size again in "
                    + (left >= 60 ? left / 60 + " min " : "") + left % 60 + " s."));
            return 0;
        }
        reset(player);
        apply(player, size);
        save(player, new Turn(size, now));
        normalAt.put(id, now + DURATION_MS);
        source.sendSuccess(() -> Component.literal("You're " + size.word + " for a minute! /" + size.command
                + " again to go back sooner."), false);
        return 1;
    }

    private static void save(ServerPlayer player, Turn turn) {
        turns.put(player.getUUID(), turn);
        if (LUCKPERMS) {
            Lp.setMeta(player.getUUID(), turn.encode());
        }
    }

    /** The size the player has from us, else null. */
    private static Size current(ServerPlayer player) {
        AttributeInstance scale = player.getAttribute(Attributes.SCALE);
        if (scale != null) {
            for (Size size : Size.values()) {
                if (scale.hasModifier(size.modifier)) {
                    return size;
                }
            }
        }
        return null;
    }

    private static void apply(ServerPlayer player, Size size) {
        AttributeInstance scale = player.getAttribute(Attributes.SCALE);
        if (scale != null && !scale.hasModifier(size.modifier)) {
            scale.addTransientModifier(new AttributeModifier(size.modifier, size.amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    /** True if the player had a size from us. */
    private static boolean reset(ServerPlayer player) {
        AttributeInstance scale = player.getAttribute(Attributes.SCALE);
        if (scale == null) {
            return false;
        }
        boolean had = false;
        for (Size size : Size.values()) {
            had |= scale.removeModifier(size.modifier);
        }
        return had;
    }

    /** Loaded only when LuckPerms is installed. */
    private static final class Lp {
        static String meta(ServerPlayer player) {
            return LuckPermsProvider.get().getPlayerAdapter(ServerPlayer.class).getMetaData(player).getMetaValue(META);
        }

        /** Saved in the background; it's done long before the player can reach another server. */
        static void setMeta(UUID id, String value) {
            LuckPermsProvider.get().getUserManager().modifyUser(id, user -> {
                user.data().clear(NodeType.META.predicate(n -> n.getMetaKey().equals(META)));
                user.data().add(MetaNode.builder(META, value).build());
            });
        }
    }
}
