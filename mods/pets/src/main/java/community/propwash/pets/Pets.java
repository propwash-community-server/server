package community.propwash.pets;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;

/**
 * Cosmetic pets: /pet <name> picks one, /pet off puts it away, /pet lists the ones you may have:
 * propwash.pets.all (every pet; admins, and ops), propwash.pets.animals, propwash.pets.drones, or one pet
 * at a time with propwash.pets.<name> (propwash.pets.fox). A pet is a baby vanilla animal that walks
 * just behind you, or one of Propwash's preset drones, complete, hovering at your shoulder (an item
 * display; only where Propwash is installed). Nothing on the
 * client: they are ordinary entities the server moves every tick. They can't be hurt, used or pushed,
 * make only the quiet sounds this mod plays for them (see sound(); /pet sound off), aren't kept in the world (removed when you leave, and any found on loading), and hide
 * while you're vanished, in spectator or dead. The choice is LuckPerms meta (propwash-pet), so it
 * follows you to every server that has this mod, and after relogging.
 *
 * <p>Custom drones (propwash.pets.code, admins for now): /pet code <share code> turns a Propwash share
 * code into your pet, "custom" in /pet afterwards; the code is kept in a shared folder (ShareDrones).
 * With propwash.pets.code a player can also keep more, each under its own name: /pet code save <name> <code>,
 * then /pet <name>; /pet code remove <name> deletes one ("custom" too).
 * Locked custom drones (propwash.pets.custom, given by staff with the code files written for the player):
 * the player's saved drones are their pets, no supporter rank needed, but without /pet code they can't change them.
 *
 * <p>Display pets (propwash.pets.display, staff): /pet display <name> while looking at a mannequin (or an
 * armor stand, any non-player living entity) gives it that pet, to show pets off; /pet display off takes
 * it away. It's kept as an entity tag on the mannequin (propwash.pet.display.<name>, so vanilla /tag does
 * the same), so it lasts: the pet comes back whenever the mannequin loads, and goes when it unloads. A
 * mannequin stands still, so its pet circles it the whole time.
 *
 * <p>Picks (/pet pick, /drone pick): each supporter gets one pet pick once, with the rank, and one drone pick
 * once, at their second month in a row (the Trails mod's propwash-supporter-since). A pick is one animal (or
 * one drone), permanent, and made in two confirms. It's kept as LuckPerms meta (propwash-pick-pet,
 * propwash-pick-drone), and usable only while the rank is active. Nothing else gives a pick.
 */
public final class Pets implements ModInitializer {
    private static final String PERMISSION = "propwash.pets.";
    private static final String META = "propwash-pet";
    /** LuckPerms meta "off" when the player switched circling off (/pet orbit off); absent: on. */
    private static final String ORBIT_META = "propwash-pet-orbit";
    /** LuckPerms meta "off" when the player muted their pet (/pet sound off); absent: on. */
    private static final String SOUND_META = "propwash-pet-sound";
    /** One-time picks, given once each: "available", or "used:<name>" once made. Absent: not given yet. */
    private static final String PET_PICK_META = "propwash-pick-pet";
    private static final String DRONE_PICK_META = "propwash-pick-drone";
    /** The Trails mod sets this while a player is a supporter: the date their streak started (yyyy-mm-dd). */
    private static final String SINCE_META = "propwash-supporter-since";
    /** Whole months in a row as a supporter before the drone pick comes. */
    private static final int DRONE_PICK_MONTHS = 2;
    /** Each click of a pick's two confirms must come within this long of the one before. */
    private static final long PICK_CONFIRM_MILLIS = 60_000;
    /** Supporters are checked for their drone pick every five minutes, not only on join. */
    private static final int PICK_CHECK_TICKS = 20 * 60 * 5;
    private static final String TAG = "propwash.pet";
    /** On drone pets, followed by the owner's UUID: how the Trails mod finds whose trail to draw. */
    private static final String DRONE_OWNER_TAG = "propwash.pet.drone.";
    private static final String TEAM = "propwash_pets";
    /** The pet name of a player's own share-code drone, and who may make one. */
    private static final String CUSTOM = "custom";
    private static final String CODE_PERMISSION = "propwash.pets.code";
    /** A locked custom drone: the player's saved code (written by staff) is their pet, but /pet code can't change it. */
    private static final String LOCKED_PERMISSION = "propwash.pets.custom";
    /** On a mannequin (or any non-player living entity), followed by a pet name: it shows that pet. */
    private static final String DISPLAY_TAG = "propwash.pet.display.";
    private static final String DISPLAY_PERMISSION = "propwash.pets.display";
    /** Using the pets a player owns (bought on Ko-fi): supporters (permissions.toml). Without it they're grey in /pet. */
    private static final String USE_PERMISSION = "propwash.pets.use";
    private static final String KOFI = "ko-fi.com/propwashfpv";
    /** Said when supporter-only pets are off for someone who isn't a supporter. */
    private static final String DISABLED = "Your pets are currently disabled as they require an active supporter rank. Resubscribe here: ";

    /** The disabled line, with the Ko-fi link clickable. */
    private static Component disabled() {
        return Component.literal(DISABLED).withStyle(ChatFormatting.RED).append(Component.literal(KOFI)
                .withStyle(ChatFormatting.RED, ChatFormatting.UNDERLINE)
                .withStyle(st -> st.withClickEvent(new ClickEvent.OpenUrl(java.net.URI.create("https://" + KOFI)))));
    }
    /** How far (blocks) /pet display looks for the mannequin you're looking at. */
    private static final double DISPLAY_REACH = 8;

    /** Baby animals: entity ids (only those that are ageable here are offered). */
    private static final List<String> BABIES = List.of("armadillo", "axolotl", "bee", "camel", "cat", "chicken", "cow",
            "donkey", "fox", "goat", "happy_ghast", "horse", "llama", "mooshroom", "mule", "ocelot", "panda", "parrot", "pig",
            "polar_bear", "rabbit", "sheep", "sniffer", "strider", "turtle", "wolf");
    private static final float DRONE_SCALE = 0.6f;
    /** Baby camels, llamas, horses, donkeys, mules and sniffers are still big: shrunk with the scale attribute (1 = a normal baby). */
    private static final Map<EntityType<?>, Double> SCALES = Map.of(EntityTypes.CAMEL, 0.7, EntityTypes.LLAMA, 0.7,
            EntityTypes.HORSE, 0.7, EntityTypes.DONKEY, 0.7, EntityTypes.MULE, 0.7, EntityTypes.SNIFFER, 0.7);
    /** Rabbit pets hop (the vanilla hop, entity event 1) instead of sitting: a hop this many ticks long, */
    private static final int HOP_TICKS = 11;
    /** this high (blocks) at the top, and when the owner stands still, one hop about every this many ticks. */
    private static final double HOP_HEIGHT = 0.3;
    private static final int HOP_IDLE_EVERY = 40;
    /** Standing still this long (ticks), pets circle: drones around the head, animals around the feet. */
    private static final int ORBIT_AFTER = 40;
    /** Orbit radius (blocks) and speed (radians a tick): drones a lap in about 4 s, animals at a walk. */
    private static final double DRONE_ORBIT = 0.9, DRONE_ORBIT_SPEED = 0.08, ANIMAL_ORBIT = 1.3, ANIMAL_ORBIT_SPEED = 0.04;
    /** While circling, a pause starts on average every PAUSE_CHANCE ticks and lasts PAUSE_MIN to PAUSE_MAX ticks. */
    private static final int PAUSE_CHANCE = 120, PAUSE_MIN = 20, PAUSE_MAX = 60;
    private static final float ANIMAL_VOLUME = 0.35f;
    /** Animals make their own ambient sound on average every ANIMAL_CHANCE ticks, never within ANIMAL_GAP of the last. */
    private static final int ANIMAL_CHANCE = 400, ANIMAL_GAP = 160;

    /**
     * A drone pet's own flying, so it doesn't look mechanical: a height that drifts to a new level now and
     * then, a circle that changes shape every lap (a bit wider or tighter, sometimes an oval, turned any
     * way), a lean into turns, and now and then a quick roll.
     */
    private static final class DroneMotion {
        /** Blocks above or below the usual height, and where it's heading. */
        double height, heightTarget;
        long nextHeight;
        /** The circle's half-axes (blocks), easing towards their targets, and the oval's direction (radians). */
        double rx = DRONE_ORBIT, rz = DRONE_ORBIT, rxTarget = DRONE_ORBIT, rzTarget = DRONE_ORBIT, axis;
        /** The orbit angle this lap started at: a new shape every full turn. */
        double lapStart = Double.NaN;
        /** Lean into turns (radians), and a roll: when it started (or -1) and which way. */
        double bank;
        long rollStart = -1, nextRoll;
        int rollSign = 1;
        /** In front of the owner's face: 1 passing above it, -1 below, 0 not there. */
        int faceSide;
        /** The rotation last sent to the client, so unchanged ticks send nothing. */
        float sentAngle = Float.NaN;
    }

    /** Height changes every HEIGHT_MIN to HEIGHT_MAX ticks, to between HEIGHT_LOW and HEIGHT_HIGH blocks off the usual. */
    private static final int HEIGHT_MIN = 60, HEIGHT_MAX = 220;
    private static final double HEIGHT_LOW = -1.0, HEIGHT_HIGH = 0.5;
    /** In front of the owner, a drone keeps out of this band round their eyes (blocks below, above). */
    private static final double FACE_BELOW = 0.35, FACE_ABOVE = 0.4;
    /** A roll every ROLL_MIN to ROLL_MAX ticks, taking ROLL_TICKS. */
    private static final int ROLL_MIN = 160, ROLL_MAX = 480, ROLL_TICKS = 14;
    /** Lean (radians) per degree turned in a tick, and at most. */
    private static final double BANK_PER_DEGREE = 0.05, BANK_MAX = 0.35;
    /**
     * Rolls and leans turn round a line this far (blocks) above the display's origin, which is at the
     * drone's bottom: so a roll swings it up and over, as a real drone's does, instead of spinning in place.
     */
    private static final float ROLL_PIVOT = 0.35f;
    /** How the drone item is turned in its display: tipped flat (-90 degrees about x), then round (180 about up). */
    private static final org.joml.Quaternionfc DRONE_BASE = new org.joml.Quaternionf(0, (float) Math.cos(Math.toRadians(-45)),
            (float) -Math.sin(Math.toRadians(-45)), 0);
    /** Display's private setters for its rotation and how the client glides to it; null: no rolls or leaning. */
    private static final java.lang.reflect.Method SET_TRANSFORMATION = displayMethod("setTransformation", com.mojang.math.Transformation.class),
            SET_DURATION = displayMethod("setTransformationInterpolationDuration", int.class),
            SET_DELAY = displayMethod("setTransformationInterpolationDelay", int.class);

    private final Map<UUID, DroneMotion> motion = new HashMap<>();

    /** What a pet name stands for: a baby of this entity type, or a full drone (a Propwash preset's drone item). */
    private record Kind(EntityType<?> baby, ItemStack drone, boolean rolls) {
        Kind(EntityType<?> baby, ItemStack drone) {
            this(baby, drone, true);
        }
    }

    /**
     * Event drones: given out at events by staff (lp user <name> permission set propwash.pets.<name>), not sold.
     * A Propwash share code each, built at start-up. Unlike other pets they need no supporter rank, and
     * propwash.pets.drones and the drone pick don't include them.
     */
    private static final Map<String, String> EVENT_DRONES = Map.of("0.6.0_launch_event_whoop", "PW21SD0CKU3ep58K1tA5f3Hf");

    private static boolean event(String name) {
        return name != null && EVENT_DRONES.containsKey(name);
    }

    /** Camera drones (the Camera Drones add-on's presets) fly smooth: they lean into turns but never roll. */
    private static final java.util.Set<String> NO_ROLLS = java.util.Set.of("cine", "tour", "compact");

    private final Map<String, Kind> kinds = new LinkedHashMap<>();
    /** Each online player's chosen pet name (absent: none). */
    private final Map<UUID, String> chosen = new HashMap<>();
    private final Map<UUID, Entity> pets = new HashMap<>();
    /** Loaded mannequins (and the like) with a display pet tag, by UUID: they own pets too. */
    private final Map<UUID, LivingEntity> displays = new HashMap<>();
    /**
     * Pets out while their owner is vanished, and whose they are: only the owner's client is sent them
     * (EntityMixin), so a vanished owner still has their pet without it giving them away.
     */
    private static final Map<Entity, UUID> PRIVATE = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether entity may be sent to viewer: false for someone else's pet while its owner is vanished. */
    public static boolean visibleTo(Entity entity, ServerPlayer viewer) {
        UUID owner = PRIVATE.get(entity);
        return owner == null || owner.equals(viewer.getUUID());
    }

    /** Each online player's share-code drones by name ("custom", then named ones), those that decode here. */
    private final Map<UUID, Map<String, Kind>> custom = new HashMap<>();
    /** A named custom drone: lower case, digits, _; not a word /pet itself uses. */
    private static final java.util.regex.Pattern CUSTOM_NAME = java.util.regex.Pattern.compile("[a-z0-9_]{1,24}");
    private static final java.util.Set<String> RESERVED = java.util.Set.of(
            "off", "code", "display", "orbit", "sound", "trail", "pick", "save", "remove", "list");
    /** Each pet owner's last position and how many ticks they've stood still there. */
    private final Map<UUID, Vec3> lastPos = new HashMap<>();
    private final Map<UUID, Integer> stillTicks = new HashMap<>();
    /** Where on its circle each orbiting pet is (radians; absent: not orbiting). */
    private final Map<UUID, Double> orbit = new HashMap<>();
    /** The tick until which each circling pet stays put (a pause). */
    private final Map<UUID, Long> pausedUntil = new HashMap<>();
    /** Players who switched circling off. */
    private final java.util.Set<UUID> noOrbit = new java.util.HashSet<>();
    /** Players who muted their pet. */
    private final java.util.Set<UUID> noSound = new java.util.HashSet<>();
    /** A pick under way: the pet name, the step (1: asked, 2: asked again) and when it runs out (millis). */
    private record PickStep(String name, int step, long expires) {
    }
    private final Map<UUID, PickStep> picking = new java.util.concurrent.ConcurrentHashMap<>();
    /** Each pet's next allowed sound tick. */
    private final Map<UUID, Long> nextSound = new HashMap<>();
    /** Rabbit pets: the tick their current hop started, and how high above its path the hop has it now. */
    private final Map<UUID, Long> hopStart = new HashMap<>();
    private final Map<UUID, Double> hopY = new HashMap<>();
    /** Mob.getAmbientSound (protected); null if it can't be reached (then animals stay quiet). */
    private static final java.lang.reflect.Method AMBIENT = ambientMethod();
    private MethodHandle isVanished;
    private long ticks;

    @Override
    public void onInitialize() {
        try {
            isVanished = MethodHandles.publicLookup().findStatic(Class.forName("me.drex.vanish.api.VanishAPI"),
                    "isVanished", MethodType.methodType(boolean.class, Entity.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            isVanished = null; // no Vanish mod
        }
        ServerLifecycleEvents.SERVER_STARTED.register(this::findKinds);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> List.copyOf(pets.keySet()).forEach(this::remove));
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
                Commands.literal("pet")
                        .executes(c -> list(c.getSource()))
                        .then(Commands.literal("code")
                                .requires(s -> s.getPlayer() != null && Perms.has(s.getPlayer(), CODE_PERMISSION))
                                .executes(c -> choose(c.getSource(), CUSTOM))
                                .then(Commands.literal("save")
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .then(Commands.argument("code", StringArgumentType.greedyString())
                                                        .executes(c -> saveCode(c.getSource(),
                                                                StringArgumentType.getString(c, "name").toLowerCase(),
                                                                StringArgumentType.getString(c, "code"))))))
                                .then(Commands.literal("remove")
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .suggests((c, b) -> {
                                                    ServerPlayer player = c.getSource().getPlayer();
                                                    if (player != null) {
                                                        custom.getOrDefault(player.getUUID(), Map.of()).keySet().forEach(b::suggest);
                                                    }
                                                    return b.buildFuture();
                                                })
                                                .executes(c -> removeCode(c.getSource(), StringArgumentType.getString(c, "name").toLowerCase()))))
                                .then(Commands.argument("code", StringArgumentType.greedyString())
                                        .executes(c -> setCode(c.getSource(), StringArgumentType.getString(c, "code")))))
                        .then(Commands.literal("display")
                                .requires(s -> s.getPlayer() != null && Perms.has(s.getPlayer(), DISPLAY_PERMISSION))
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .suggests((c, b) -> {
                                            kinds.keySet().forEach(b::suggest);
                                            b.suggest("off");
                                            return b.buildFuture();
                                        })
                                        .executes(c -> display(c.getSource(), StringArgumentType.getString(c, "name").toLowerCase()))))
                        .then(Commands.literal("orbit")
                                .then(Commands.literal("on").executes(c -> setOrbit(c.getSource(), true)))
                                .then(Commands.literal("off").executes(c -> setOrbit(c.getSource(), false))))
                        .then(Commands.literal("sound")
                                .then(Commands.literal("on").executes(c -> setSound(c.getSource(), true)))
                                .then(Commands.literal("off").executes(c -> setSound(c.getSource(), false))))
                        .then(Commands.literal("trail")
                                .then(Commands.literal("on").executes(c -> setTrail(c.getSource(), true)))
                                .then(Commands.literal("off").executes(c -> setTrail(c.getSource(), false))))
                        .then(pick(true))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .suggests((c, b) -> {
                                    ServerPlayer player = c.getSource().getPlayer();
                                    if (player != null) {
                                        available(player).forEach(b::suggest);
                                    }
                                    b.suggest("off");
                                    return b.buildFuture();
                                })
                                .executes(c -> choose(c.getSource(), StringArgumentType.getString(c, "name").toLowerCase())))));
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
                Commands.literal("drone").executes(c -> pickList(c.getSource(), false)).then(pick(false))));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            picks(handler.player, true);
            String name = Perms.meta(handler.player, META);
            if (name != null) {
                chosen.put(handler.player.getUUID(), name);
            }
            Map<String, Kind> drones = new LinkedHashMap<>();
            ShareDrones.loadAll(handler.player.getUUID()).forEach((droneName, code) -> {
                ShareDrones.Result result = ShareDrones.decode(code);
                if (result.drone() != null) {
                    drones.put(droneName, new Kind(null, result.drone()));
                }
            });
            if (!drones.isEmpty()) {
                custom.put(handler.player.getUUID(), drones);
            }
            if ("off".equals(Perms.meta(handler.player, ORBIT_META))) {
                noOrbit.add(handler.player.getUUID());
            }
            if ("off".equals(Perms.meta(handler.player, SOUND_META))) {
                noSound.add(handler.player.getUUID());
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            forget(handler.player.getUUID());
            chosen.remove(handler.player.getUUID());
            custom.remove(handler.player.getUUID());
            noOrbit.remove(handler.player.getUUID());
            noSound.remove(handler.player.getUUID());
            picking.remove(handler.player.getUUID());
        });
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            // A pet left in the world (a crash, an older chunk): gone as soon as it loads.
            if (entity.entityTags().contains(TAG) && !pets.containsValue(entity)) {
                entity.discard();
            } else if (entity instanceof LivingEntity owner && !(entity instanceof ServerPlayer) && displayName(owner) != null) {
                displays.put(owner.getUUID(), owner);
            }
        });
        // A mannequin unloaded or killed: tick() sees it's removed and its pet goes too (it comes back
        // when the mannequin loads again). Not here: discarding the pet mid-unload could hit its chunk.
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                entity.entityTags().contains(TAG) ? InteractionResult.FAIL : InteractionResult.PASS);
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                entity.entityTags().contains(TAG) ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    /** The pets this server can show: babies that really are ageable, and every Propwash drone preset. */
    private void findKinds(MinecraftServer server) {
        for (String id : BABIES) {
            BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace(id)).ifPresent(type -> {
                Entity test = type.create(server.overworld(), EntitySpawnReason.COMMAND);
                if (test instanceof AgeableMob) {
                    kinds.put(id, new Kind(type, null));
                }
            });
        }
        kinds.putAll(presetDrones());
        EVENT_DRONES.forEach((name, code) -> {
            ShareDrones.Result result = ShareDrones.decode(code);
            if (result.drone() != null) {
                kinds.put(name, new Kind(null, result.drone()));
            } else {
                org.slf4j.LoggerFactory.getLogger("pets").warn("Event drone {} not available: {}", name, result.error());
            }
        });
        org.slf4j.LoggerFactory.getLogger("pets").info("Pets: {}", kinds.keySet());
    }

    /**
     * Propwash's drone presets as full drone items (frame, motors, props, paint), by preset name (the id's
     * path): PropwashApi.builds().presets() and createDrone(preset.data()). By reflection, so this mod
     * runs without Propwash (then: no drone pets). Custom model data "blur" makes Propwash (0.6 on) draw
     * the props spinning, as in flight; older Propwash ignores it and draws them still.
     */
    private static Map<String, Kind> presetDrones() {
        Map<String, Kind> drones = new LinkedHashMap<>();
        try {
            Object builds = Class.forName("de.lardtom.propwash.api.PropwashApi").getMethod("builds").invoke(null);
            java.lang.reflect.Method create = null;
            for (Object preset : (List<?>) builds.getClass().getMethod("presets").invoke(builds)) {
                Object data = preset.getClass().getMethod("data").invoke(preset);
                Identifier id = (Identifier) preset.getClass().getMethod("id").invoke(preset);
                if (create == null) {
                    create = java.util.Arrays.stream(builds.getClass().getMethods())
                            .filter(m -> m.getName().equals("createDrone") && m.getParameterCount() == 1).findFirst().orElseThrow();
                }
                ItemStack drone = (ItemStack) create.invoke(builds, data);
                if (!drone.isEmpty()) {
                    drone.set(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA,
                            new net.minecraft.world.item.component.CustomModelData(List.of(), List.of(), List.of("blur"), List.of()));
                    drones.put(id.getPath(), new Kind(null, drone, !NO_ROLLS.contains(id.getPath())));
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("pets").info("No drone pets (Propwash presets not available): {}", e.toString());
        }
        return drones;
    }

    /** Every pet, always: ops (level 2, even with LuckPerms) and propwash.pets.all (admins). */
    private static boolean everything(ServerPlayer player) {
        return player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)
                || Perms.has(player, PERMISSION + "all");
    }

    /** Owned and usable now: everything(), owned with propwash.pets.use (an active supporter rank), or an owned event drone. */
    private boolean usable(ServerPlayer player, String name) {
        return permitted(player, name) && (isCustom(player.getUUID(), name) || event(name) || everything(player) || Perms.has(player, USE_PERMISSION));
    }

    /** Is this pet the player's (listed in /pet): ops (level 2, even with LuckPerms), propwash.pets.all (admins), .animals or .drones, or .<name> (bought on Ko-fi). */
    private boolean permitted(ServerPlayer player, String name) {
        if (CUSTOM.equals(name) || isCustom(player.getUUID(), name)) {
            return isCustom(player.getUUID(), name)
                    && (Perms.has(player, CODE_PERMISSION) || Perms.has(player, LOCKED_PERMISSION));
        }
        if (kinds.containsKey(name)
                && player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) {
            return true;
        }
        Kind kind = kinds.get(name);
        if (kind == null) {
            return false;
        }
        return Perms.has(player, PERMISSION + "all")
                || !event(name) && Perms.has(player, PERMISSION + (kind.baby() != null ? "animals" : "drones"))
                || Perms.has(player, PERMISSION + name);
    }

    /** The pets this player may have here, in /pet's order. */
    private List<String> available(ServerPlayer player) {
        List<String> names = new ArrayList<>(custom.getOrDefault(player.getUUID(), Map.of()).keySet().stream()
                .filter(name -> permitted(player, name)).toList());
        kinds.keySet().stream().filter(name -> !names.contains(name) && permitted(player, name)).forEach(names::add);
        return names;
    }

    /** Is this one of the player's share-code drones ("custom" or a named one)? */
    private boolean isCustom(UUID player, String name) {
        return name != null && custom.getOrDefault(player, Map.of()).containsKey(name);
    }

    /** What the pet name stands for, for this player (their share-code drones first); null: nothing. */
    private Kind kind(UUID player, String name) {
        if (name == null) {
            return null;
        }
        Kind own = custom.getOrDefault(player, Map.of()).get(name);
        return own != null || CUSTOM.equals(name) ? own : kinds.get(name);
    }

    private int list(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        List<String> names = new ArrayList<>(available(player));
        if (names.isEmpty()) {
            source.sendFailure(Component.literal("You have no pets yet. They're on Ko-fi, for supporters: " + KOFI));
            return 0;
        }
        String mine = chosen.get(player.getUUID());
        MutableComponent line = Component.literal("Pets (click one): ").withStyle(ChatFormatting.GRAY);
        boolean first = true;
        names.add("off");
        for (String name : names) {
            if (!first) {
                line.append(Component.literal(", ").withStyle(ChatFormatting.GRAY));
            }
            first = false;
            boolean ok = name.equals("off") || usable(player, name);
            line.append(Component.literal(name.replace('_', ' '))
                    .withStyle(!ok ? ChatFormatting.DARK_GRAY : name.equals(mine) ? ChatFormatting.GOLD : ChatFormatting.YELLOW)
                    .withStyle(s -> ok ? s.withClickEvent(new ClickEvent.RunCommand("/pet " + name))
                            : s.withHoverEvent(new HoverEvent.ShowText(Component.literal("Resubscribe to supporter for access: " + KOFI)))));
        }
        source.sendSuccess(() -> line, false);
        return 1;
    }

    private int choose(CommandSourceStack source, String name) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        boolean off = name.equals("off");
        if (!off && kind(player.getUUID(), name) == null) {
            source.sendFailure(Component.literal(CUSTOM.equals(name)
                    ? "You have no custom drone here. /pet code <share code> makes one."
                    : "There's no pet called " + name + " here. /pet lists them."));
            return 0;
        }
        if (!off && !permitted(player, name)) {
            source.sendFailure(Component.literal(available(player).isEmpty()
                    ? "You have no pets yet. They're on Ko-fi, for supporters: " + KOFI
                    : "That pet isn't yours. /pet lists yours."));
            return 0;
        }
        if (!off && !usable(player, name)) {
            source.sendFailure(disabled());
            return 0;
        }
        UUID id = player.getUUID();
        remove(id);
        if (off) {
            chosen.remove(id);
        } else {
            chosen.put(id, name);
        }
        Perms.setMeta(id, META, off ? null : name);
        source.sendSuccess(() -> Component.literal(off ? "Your pet is away. /pet brings one back."
                : "Your pet: " + name.replace('_', ' ') + ". /pet off puts it away.").withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    /** /pet code <share code>: the drone from a Propwash share code becomes the player's pet ("custom"). */
    private int setCode(CommandSourceStack source, String code) {
        return saveCode(source, CUSTOM, code);
    }

    /** /pet code save <name> <share code>: keeps a share-code drone under that name (or "custom"), and picks it. */
    private int saveCode(CommandSourceStack source, String name, String code) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        if (!CUSTOM.equals(name) && (!CUSTOM_NAME.matcher(name).matches() || RESERVED.contains(name) || kinds.containsKey(name))) {
            source.sendFailure(Component.literal(kinds.containsKey(name)
                    ? "There's already a pet called " + name + "; pick another name."
                    : "Names are up to 24 letters, digits and _, and not a /pet word (off, code, ...)."));
            return 0;
        }
        ShareDrones.Result result = ShareDrones.decode(code);
        if (result.drone() == null) {
            source.sendFailure(Component.literal(result.error()));
            return 0;
        }
        try {
            ShareDrones.save(player.getUUID(), name, code);
        } catch (java.io.IOException e) {
            org.slf4j.LoggerFactory.getLogger("pets").warn("Saving {}'s share code failed", player.getScoreboardName(), e);
            source.sendFailure(Component.literal("Couldn't save that code: " + e.getMessage()));
            return 0;
        }
        Map<String, Kind> drones = custom.computeIfAbsent(player.getUUID(), id -> new LinkedHashMap<>());
        if (CUSTOM.equals(name)) { // "custom" stays first in /pet
            Map<String, Kind> rest = new LinkedHashMap<>(drones);
            rest.remove(CUSTOM);
            drones.clear();
            drones.put(CUSTOM, new Kind(null, result.drone()));
            drones.putAll(rest);
        } else {
            drones.put(name, new Kind(null, result.drone()));
        }
        remove(player.getUUID()); // a new look, if that drone was already out
        if (!result.unknownParts().isEmpty()) {
            source.sendSuccess(() -> Component.literal("Parts this server doesn't have were left out: "
                    + result.unknownParts()).withStyle(ChatFormatting.GRAY), false);
        }
        return choose(source, name);
    }

    /** /pet code remove <name>: deletes one of the player's share-code drones ("custom" too). */
    private int removeCode(CommandSourceStack source, String name) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        if (!isCustom(player.getUUID(), name)) {
            source.sendFailure(Component.literal("You have no custom drone called " + name + "."));
            return 0;
        }
        try {
            ShareDrones.delete(player.getUUID(), name);
        } catch (java.io.IOException e) {
            org.slf4j.LoggerFactory.getLogger("pets").warn("Deleting {}'s share code {} failed", player.getScoreboardName(), name, e);
            source.sendFailure(Component.literal("Couldn't delete it: " + e.getMessage()));
            return 0;
        }
        custom.get(player.getUUID()).remove(name);
        if (name.equals(chosen.get(player.getUUID()))) {
            choose(source, "off");
        }
        source.sendSuccess(() -> Component.literal("Deleted your custom drone " + name + ".").withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    /** The display pet name tagged on this entity, or null. */
    private static String displayName(Entity entity) {
        for (String tag : entity.entityTags()) {
            if (tag.startsWith(DISPLAY_TAG)) {
                return tag.substring(DISPLAY_TAG.length());
            }
        }
        return null;
    }

    /** /pet display <name>|off: gives the mannequin you're looking at a pet (or takes it away), by its tag. */
    private int display(CommandSourceStack source, String name) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        boolean off = name.equals("off");
        if (!off && !kinds.containsKey(name)) {
            source.sendFailure(Component.literal("There's no pet called " + name + " here."));
            return 0;
        }
        Vec3 eye = player.getEyePosition(), end = eye.add(player.getViewVector(1).scale(DISPLAY_REACH));
        var hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(player, eye, end,
                player.getBoundingBox().expandTowards(end.subtract(eye)).inflate(1),
                e -> e instanceof LivingEntity && !(e instanceof net.minecraft.world.entity.player.Player)
                        && !e.entityTags().contains(TAG), DISPLAY_REACH * DISPLAY_REACH);
        if (hit == null || !(hit.getEntity() instanceof LivingEntity owner)) {
            source.sendFailure(Component.literal("Look at a mannequin (or armor stand) within " + (int) DISPLAY_REACH + " blocks."));
            return 0;
        }
        String old = displayName(owner);
        if (old != null) {
            owner.removeTag(DISPLAY_TAG + old);
        }
        forget(owner.getUUID());
        if (off) {
            displays.remove(owner.getUUID());
        } else {
            owner.addTag(DISPLAY_TAG + name);
            displays.put(owner.getUUID(), owner);
        }
        String what = owner.getName().getString();
        source.sendSuccess(() -> Component.literal(off ? (old == null ? what + " had no pet." : what + "'s pet is away.")
                : what + " now shows " + name.replace('_', ' ') + ". /pet display off (looking at it) takes it away.")
                .withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    /** /pet orbit on|off: whether the pet circles you when you stand still; saved in LuckPerms meta. */
    private int setOrbit(CommandSourceStack source, boolean on) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        UUID id = player.getUUID();
        if (on) {
            noOrbit.remove(id);
        } else {
            noOrbit.add(id);
        }
        Perms.setMeta(id, ORBIT_META, on ? null : "off");
        source.sendSuccess(() -> Component.literal(on ? "Your pet circles you when you stand still. /pet orbit off to stop."
                : "Your pet stays put when you stand still. /pet orbit on to circle again.").withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    /** /pet sound on|off: whether your pet makes sounds (for everyone near it); saved in LuckPerms meta. */
    /** /pet trail on|off: the same as the Trails mod's /trail pet on|off (it draws the drone pet's trail). */
    private int setTrail(CommandSourceStack source, boolean on) {
        if (source.getPlayer() == null) {
            return 0;
        }
        var dispatcher = source.getServer().getCommands().getDispatcher();
        if (dispatcher.getRoot().getChild("trail") == null || dispatcher.getRoot().getChild("trail").getChild("pet") == null) {
            source.sendFailure(Component.literal("Drone pet trails aren't on this server."));
            return 0;
        }
        source.getServer().getCommands().performPrefixedCommand(source, "trail pet " + (on ? "on" : "off"));
        return 1;
    }

    private int setSound(CommandSourceStack source, boolean on) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        UUID id = player.getUUID();
        if (on) {
            noSound.remove(id);
        } else {
            noSound.add(id);
        }
        Perms.setMeta(id, SOUND_META, on ? null : "off");
        source.sendSuccess(() -> Component.literal(on ? "Your pet makes sounds. /pet sound off to mute it."
                : "Your pet is quiet. /pet sound on to hear it again.").withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static String pickMeta(boolean animal) {
        return animal ? PET_PICK_META : DRONE_PICK_META;
    }

    private static String pickWord(boolean animal) {
        return animal ? "pet" : "drone";
    }

    /** Whoever has the propwash.pets.use rank (an active supporter), or everything (admins, ops). */
    private boolean supporter(ServerPlayer player) {
        return everything(player) || Perms.has(player, USE_PERMISSION);
    }

    /** Whole months since a supporter streak started (yyyy-mm-dd, as the Trails mod writes it); 0 if unreadable. */
    private static int months(String since) {
        try {
            return (int) Math.max(0, ChronoUnit.MONTHS.between(LocalDate.parse(since.trim()), LocalDate.now()));
        } catch (DateTimeParseException e) {
            return 0;
        }
    }

    /** Gives this player the one-time picks they have earned, and says so while one waits. remind: on join. */
    private void picks(ServerPlayer player, boolean remind) {
        if (!Perms.enabled() || everything(player)) {
            return;
        }
        UUID id = player.getUUID();
        boolean supporter = supporter(player);
        String pet = Perms.meta(player, PET_PICK_META);
        boolean newPet = pet == null && supporter;
        if (newPet) {
            Perms.setMeta(id, PET_PICK_META, "available");
            pet = "available";
        }
        String since = Perms.meta(player, SINCE_META);
        String drone = Perms.meta(player, DRONE_PICK_META);
        boolean newDrone = drone == null && since != null && months(since) >= DRONE_PICK_MONTHS;
        if (newDrone) {
            Perms.setMeta(id, DRONE_PICK_META, "available");
            drone = "available";
        }
        if (newPet || (remind && "available".equals(pet))) {
            announce(player, true, newPet, supporter);
        }
        if (newDrone || (remind && "available".equals(drone))) {
            announce(player, false, newDrone, supporter);
        }
    }

    /** The reminder (and, when earned just now, the news) of a waiting pick: clickable, until it's made. */
    private void announce(ServerPlayer player, boolean animal, boolean earned, boolean supporter) {
        String what = pickWord(animal);
        String command = "/" + what + " pick";
        MutableComponent line;
        if (supporter) {
            line = Component.literal(earned
                            ? "You earned a " + what + " token! Thank you for supporting the server! "
                            : "You have a " + what + " token waiting! ")
                    .withStyle(ChatFormatting.GOLD)
                    .append(Component.literal("[Redeem it: " + command + "]").withStyle(ChatFormatting.GREEN)
                            .withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(command))))
                    .append(Component.literal(" It's permanent: You get one pick. Take your time.")
                            .withStyle(ChatFormatting.GRAY));
        } else {
            line = Component.literal("You have a " + what + " pick saved. You can use it while your supporter rank is active: " + KOFI)
                    .withStyle(ChatFormatting.GRAY);
        }
        player.sendSystemMessage(line);
    }

    /** Why this player can't make this pick now, or null if they can. */
    private String pickProblem(ServerPlayer player, String name, boolean animal) {
        String what = pickWord(animal);
        if (!Perms.enabled()) {
            return "Picks need LuckPerms, which this server doesn't have.";
        }
        String token = Perms.meta(player, pickMeta(animal));
        if (token == null) {
            return animal
                    ? "You don't have a pet pick yet. You get one, once, with the supporter rank (" + KOFI + ")."
                    : "You don't have a drone pick yet. You get one after " + DRONE_PICK_MONTHS + " months as a supporter in a row.";
        }
        if (token.startsWith("used:")) {
            return "You've already made your " + what + " pick (" + token.substring("used:".length()).replace('_', ' ')
                    + "). It's permanent and can't be changed.";
        }
        if (!supporter(player)) {
            return "Your " + what + " pick is saved. You can use it while your supporter rank is active: " + KOFI;
        }
        if (permitted(player, name)) {
            return "You already have " + name.replace('_', ' ') + ", so pick another one.";
        }
        return null;
    }

    /** /pet pick and /drone pick: one animal (or drone) to choose, in two confirms. */
    private LiteralArgumentBuilder<CommandSourceStack> pick(boolean animal) {
        return Commands.literal("pick")
                .executes(c -> pickList(c.getSource(), animal))
                .then(Commands.argument("name", StringArgumentType.word())
                        .suggests((c, b) -> {
                            kinds.forEach((name, kind) -> {
                                if ((kind.baby() != null) == animal && !event(name)) {
                                    b.suggest(name);
                                }
                            });
                            return b.buildFuture();
                        })
                        .executes(c -> pickStep(c.getSource(), StringArgumentType.getString(c, "name").toLowerCase(), animal, 1))
                        .then(Commands.literal("continue")
                                .executes(c -> pickStep(c.getSource(), StringArgumentType.getString(c, "name").toLowerCase(), animal, 2)))
                        .then(Commands.literal("lock")
                                .executes(c -> pickLock(c.getSource(), StringArgumentType.getString(c, "name").toLowerCase(), animal))));
    }

    private int pickList(CommandSourceStack source, boolean animal) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        String what = pickWord(animal);
        String base = "/" + what + " pick";
        if (!Perms.enabled()) {
            source.sendFailure(Component.literal("Picks need LuckPerms, which this server doesn't have."));
            return 0;
        }
        String token = Perms.meta(player, pickMeta(animal));
        if (token == null) {
            source.sendFailure(Component.literal(animal
                    ? "You don't have a pet pick yet. You get one, once, with the supporter rank (" + KOFI + ")."
                    : "You don't have a drone pick yet. You get one after " + DRONE_PICK_MONTHS + " months as a supporter in a row."));
            return 0;
        }
        if (token.startsWith("used:")) {
            source.sendFailure(Component.literal(pickProblem(player, "", animal)));
            return 0;
        }
        if (!supporter(player)) {
            source.sendFailure(Component.literal("Your " + what + " pick is saved. You can use it while your supporter rank is active: " + KOFI));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Your " + what + " pick: you get ONE, and it is PERMANENT. You can't change it later.")
                .withStyle(ChatFormatting.GOLD), false);
        MutableComponent line = Component.literal("Click one, then confirm twice: ").withStyle(ChatFormatting.GRAY);
        boolean first = true;
        for (Map.Entry<String, Kind> entry : kinds.entrySet()) {
            if ((entry.getValue().baby() != null) != animal || event(entry.getKey())) {
                continue;
            }
            String name = entry.getKey();
            if (!first) {
                line.append(Component.literal(", ").withStyle(ChatFormatting.GRAY));
            }
            first = false;
            boolean owned = permitted(player, name);
            line.append(Component.literal(name.replace('_', ' '))
                    .withStyle(owned ? ChatFormatting.DARK_GRAY : ChatFormatting.YELLOW)
                    .withStyle(s -> owned
                            ? s.withHoverEvent(new HoverEvent.ShowText(Component.literal("You already have this one, so it can't be your pick.")))
                            : s.withClickEvent(new ClickEvent.RunCommand(base + " " + name))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Choose this as your permanent " + what + " pick")))));
        }
        source.sendSuccess(() -> line, false);
        return 1;
    }

    /** A pick's confirms: step 1 warns and asks; step 2 asks again. Both say it's permanent. */
    private int pickStep(CommandSourceStack source, String name, boolean animal, int step) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        String what = pickWord(animal);
        String base = "/" + what + " pick";
        String shown = name.replace('_', ' ');
        Kind kind = kinds.get(name);
        if (kind == null || (kind.baby() != null) != animal || event(name)) {
            source.sendFailure(Component.literal("There's no " + what + " called " + shown + ". " + base + " lists them."));
            return 0;
        }
        String problem = pickProblem(player, name, animal);
        if (problem != null) {
            picking.remove(player.getUUID());
            source.sendFailure(Component.literal(problem));
            return 0;
        }
        UUID id = player.getUUID();
        long expires = System.currentTimeMillis() + PICK_CONFIRM_MILLIS;
        if (step == 1) {
            picking.put(id, new PickStep(name, 1, expires));
            source.sendSuccess(() -> Component.literal("Step 1 of 2: you're choosing " + shown + " as your " + what + " pick. ")
                    .withStyle(ChatFormatting.GOLD)
                    .append(Component.literal("This is PERMANENT. It can't be changed later, and your one " + what + " pick is used up for good. ")
                            .withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal("[Continue]").withStyle(ChatFormatting.GREEN)
                            .withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(base + " " + name + " continue"))))
                    .append(Component.literal("  (Ignore this to cancel.)").withStyle(ChatFormatting.GRAY)), false);
            return 1;
        }
        PickStep current = picking.get(id);
        if (current == null || current.step() != 1 || !current.name().equals(name) || System.currentTimeMillis() > current.expires()) {
            source.sendFailure(Component.literal("That confirmation has expired or doesn't match. Start again: " + base));
            return 0;
        }
        picking.put(id, new PickStep(name, 2, expires));
        source.sendSuccess(() -> Component.literal("Step 2 of 2: are you sure? Locking in " + shown + " is FINAL. ")
                .withStyle(ChatFormatting.RED)
                .append(Component.literal("Your " + what + " pick is used up forever, and you can never pick again. ")
                        .withStyle(ChatFormatting.YELLOW))
                .append(Component.literal("[Lock in " + shown + "]").withStyle(ChatFormatting.DARK_RED)
                        .withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(base + " " + name + " lock"))))
                .append(Component.literal("  ")
                        .append(Component.literal("[Go back]").withStyle(ChatFormatting.GRAY)
                                .withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(base))))), false);
        return 1;
    }

    /** The last step: gives the pet (its permission, kept in LuckPerms) and uses the pick up for good. */
    private int pickLock(CommandSourceStack source, String name, boolean animal) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            return 0;
        }
        String what = pickWord(animal);
        String base = "/" + what + " pick";
        UUID id = player.getUUID();
        PickStep current = picking.remove(id);
        if (current == null || current.step() != 2 || !current.name().equals(name) || System.currentTimeMillis() > current.expires()) {
            source.sendFailure(Component.literal("That confirmation has expired or doesn't match. Start again: " + base));
            return 0;
        }
        String problem = pickProblem(player, name, animal);
        if (problem != null) {
            source.sendFailure(Component.literal(problem));
            return 0;
        }
        Perms.grant(id, PERMISSION + name);
        Perms.setMeta(id, pickMeta(animal), "used:" + name);
        org.slf4j.LoggerFactory.getLogger("pets").info("{} made their {} pick: {}", player.getScoreboardName(), what, name);
        String shown = name.replace('_', ' ');
        source.sendSuccess(() -> Component.literal("Locked in: " + shown + " is yours, forever. Your " + what + " pick is used up and can't be changed. ")
                .withStyle(ChatFormatting.GREEN)
                .append(Component.literal("Bring it out with /pet " + name + ".").withStyle(ChatFormatting.GRAY)), false);
        return 1;
    }

    private static java.lang.reflect.Method ambientMethod() {
        try {
            java.lang.reflect.Method m = net.minecraft.world.entity.Mob.class.getDeclaredMethod("getAmbientSound");
            m.setAccessible(true);
            return m;
        } catch (ReflectiveOperationException | RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger("pets").info("Animal pets stay quiet: {}", e.toString());
            return null;
        }
    }

    /**
     * Pet sounds, played by the server at the pet (the pets themselves are Silent): an animal now and then
     * makes its own ambient sound at a baby's pitch, quietly, under "Friendly creatures". Drones stay quiet:
     * Propwash's motor sound is synthesized on the client for real drone entities, and its one server-side
     * sound (drone.motor_sample, a 2 s loop replayed) didn't sound good.
     */
    private void sound(LivingEntity player, Entity pet, Kind kind, Vec3 step) {
        UUID id = player.getUUID();
        if (noSound.contains(id) || nextSound.getOrDefault(id, 0L) > ticks) {
            return;
        }
        if (kind.baby() == null) {
            return;
        }
        ServerLevel level = level(player);
        var random = java.util.concurrent.ThreadLocalRandom.current();
        if (AMBIENT == null || !(pet instanceof net.minecraft.world.entity.Mob mob) || random.nextInt(ANIMAL_CHANCE) != 0) {
            return;
        }
        try {
            if (AMBIENT.invoke(mob) instanceof net.minecraft.sounds.SoundEvent ambient) {
                level.playSound(null, pet.getX(), pet.getY(), pet.getZ(), ambient, net.minecraft.sounds.SoundSource.NEUTRAL,
                        ANIMAL_VOLUME, mob.getVoicePitch());
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return;
        }
        nextSound.put(id, ticks + ANIMAL_GAP);
    }

    private void tick(MinecraftServer server) {
        ticks++;
        if (ticks % PICK_CHECK_TICKS == 0) {
            server.getPlayerList().getPlayers().forEach(player -> picks(player, false));
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            Kind kind = kind(id, chosen.get(id));
            Entity pet = pets.get(id);
            if (kind == null || gone(player)) {
                remove(id);
                continue;
            }
            boolean vanished = vanished(player);
            boolean toggled = pet != null && PRIVATE.containsKey(pet) != vanished;
            // Supporter rank gone: the pet goes away (and comes back with the rank: the choice is kept).
            if (pet != null && ticks % 100 == Math.floorMod(id.hashCode(), 100) && !usable(player, chosen.get(id))) {
                remove(id);
                player.sendSystemMessage(disabled());
                continue;
            }
            if (pet != null && (pet.isRemoved() || pet.level() != player.level() || toggled)) {
                // Vanished or back: a new pet, so who is sent it starts over (entity tracking only asks once).
                remove(id);
                pet = null;
            }
            if (pet == null) {
                if (!toggled && ticks % 20 != Math.floorMod(id.hashCode(), 20) || !usable(player, chosen.get(id))) {
                    continue; // at most once a second per player, and only while allowed
                }
                pet = spawn(player, kind, vanished);
                if (pet == null) {
                    continue;
                }
            }
            follow(player, pet, kind);
        }
        var it = displays.values().iterator();
        while (it.hasNext()) {
            LivingEntity owner = it.next();
            UUID id = owner.getUUID();
            String name = displayName(owner);
            Kind kind = kinds.get(name);
            if (owner.isRemoved() || name == null) {
                it.remove(); // unloaded, killed, or its tag taken off
                forget(id);
                continue;
            }
            Entity pet = pets.get(id);
            if (kind == null || !owner.isAlive()) {
                remove(id);
                continue;
            }
            if (pet != null && (pet.isRemoved() || pet.level() != owner.level())) {
                remove(id);
                pet = null;
            }
            if (pet == null) {
                if (ticks % 20 != Math.floorMod(id.hashCode(), 20)) {
                    continue;
                }
                pet = spawn(owner, kind, false);
                if (pet == null) {
                    continue;
                }
            }
            follow(owner, pet, kind);
        }
    }

    /** Puts away this owner's pet and drops everything remembered about how it moves. */
    private void forget(UUID id) {
        remove(id);
        lastPos.remove(id);
        stillTicks.remove(id);
        orbit.remove(id);
        pausedUntil.remove(id);
        nextSound.remove(id);
        motion.remove(id);
        hopStart.remove(id);
        hopY.remove(id);
    }

    private static ServerLevel level(LivingEntity owner) {
        return (ServerLevel) owner.level();
    }

    /** No pet at all: spectating or dead. */
    private static boolean gone(ServerPlayer player) {
        return player.isSpectator() || !player.isAlive();
    }

    /** Vanished (Vanish mod): the pet stays, seen only by its owner. */
    private boolean vanished(ServerPlayer player) {
        try {
            return isVanished != null && (boolean) isVanished.invokeExact((Entity) player);
        } catch (Throwable e) {
            return false;
        }
    }

    private Entity spawn(LivingEntity player, Kind kind, boolean onlyOwner) {
        ServerLevel level = level(player);
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("Invulnerable", true);
        tag.putBoolean("Silent", true);
        tag.putBoolean("NoGravity", true);
        EntityType<?> type;
        if (kind.baby() != null) {
            type = kind.baby();
            tag.putBoolean("NoAI", true);
            tag.putInt("Age", -24000);
            tag.putBoolean("AgeLocked", true);
        } else {
            type = EntityTypes.ITEM_DISPLAY;
            var item = ItemStack.CODEC.encodeStart(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), kind.drone())
                    .result().orElse(null);
            if (item == null) {
                return null;
            }
            tag.put("item", item);
            // "fixed" is how Propwash draws the whole built drone; it stands upright then, so tip it flat.
            tag.putString("item_display", "fixed");
            // The client glides between the positions this sends every tick.
            tag.putInt("teleport_duration", 2);
            CompoundTag transformation = new CompoundTag();
            transformation.put("translation", floats(0, 0, 0));
            float half = (float) Math.toRadians(-90) / 2;
            // Tipped flat (-90° about x), then turned round (180° about up), or its nose points back at you.
            transformation.put("left_rotation", floats(0, (float) Math.cos(half), (float) -Math.sin(half), 0));
            transformation.put("right_rotation", floats(0, 0, 0, 1));
            transformation.put("scale", floats(DRONE_SCALE, DRONE_SCALE, DRONE_SCALE));
            tag.put("transformation", transformation);
        }
        Entity pet = EntityType.loadEntityRecursive(type, tag, level, EntitySpawnReason.COMMAND, e -> e);
        if (pet == null) {
            return null;
        }
        pet.addTag(TAG);
        if (kind.baby() != null && SCALES.containsKey(kind.baby()) && pet instanceof LivingEntity living) {
            var scale = living.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.SCALE);
            if (scale != null) {
                scale.setBaseValue(SCALES.get(kind.baby()));
            }
        }
        if (kind.drone() != null) {
            // The Trails mod draws the owner's drone trail behind a drone pet, found by this tag.
            pet.addTag(DRONE_OWNER_TAG + player.getUUID());
        }
        Vec3 at = target(player, pet, kind);
        pet.snapTo(at.x, at.y, at.z, player.getYRot(), 0);
        motion.remove(player.getUUID()); // a fresh pet starts level, at the usual height
        pets.put(player.getUUID(), pet); // before adding, so ENTITY_LOAD knows it
        if (onlyOwner) {
            PRIVATE.put(pet, player.getUUID()); // before adding too: tracking decides who sees it then
        }
        level.addFreshEntity(pet);
        Scoreboard scoreboard = level.getServer().getScoreboard();
        PlayerTeam team = scoreboard.getPlayerTeam(TEAM);
        if (team == null) {
            team = scoreboard.addPlayerTeam(TEAM);
            team.setCollisionRule(Team.CollisionRule.NEVER);
        }
        scoreboard.addPlayerToTeam(pet.getScoreboardName(), team);
        return pet;
    }

    static ListTag floats(float... values) {
        ListTag list = new ListTag();
        for (float v : values) {
            list.add(FloatTag.valueOf(v));
        }
        return list;
    }

    private void remove(UUID id) {
        Entity pet = pets.remove(id);
        if (pet != null) {
            PRIVATE.remove(pet);
            Scoreboard scoreboard = pet.level().getServer().getScoreboard();
            PlayerTeam team = scoreboard.getPlayerTeam(TEAM);
            if (team != null && team.getPlayers().contains(pet.getScoreboardName())) {
                scoreboard.removePlayerFromTeam(pet.getScoreboardName(), team);
            }
            pet.discard();
        }
    }

    /**
     * Where the pet wants to be: babies just behind and to the right on the ground, drones at the right
     * shoulder; when the player has stood still a while, going round them (drones at head height, animals
     * on the ground at their feet), starting from where the pet is.
     */
    private Vec3 target(LivingEntity player, Entity pet, Kind kind) {
        UUID id = player.getUUID();
        Vec3 p = player.position();
        Vec3 last = lastPos.put(id, p);
        int still = last != null && last.distanceToSqr(p) < 0.0004 ? stillTicks.merge(id, 1, Integer::sum) : 0;
        if (still == 0) {
            stillTicks.put(id, 0);
            orbit.remove(id);
        }
        boolean drone = kind.drone() != null;
        double bob = drone ? Math.sin((ticks + player.getId()) / 12.0) * 0.08 : 0;
        if (still >= ORBIT_AFTER && !noOrbit.contains(id)) {
            // Not a perfect circle: speed, radius and (drones) height drift slowly, each owner's pet in its
            // own rhythm, and now and then it stops a moment.
            double seed = (id.hashCode() & 0xffff) / 1000.0, t = ticks / 20.0;
            long pause = pausedUntil.getOrDefault(id, 0L);
            if (pause <= ticks && orbit.containsKey(id)
                    && java.util.concurrent.ThreadLocalRandom.current().nextInt(PAUSE_CHANCE) == 0) {
                pause = ticks + java.util.concurrent.ThreadLocalRandom.current().nextInt(PAUSE_MIN, PAUSE_MAX + 1);
                pausedUntil.put(id, pause);
            }
            double speed = (drone ? DRONE_ORBIT_SPEED : ANIMAL_ORBIT_SPEED) * (1 + 0.25 * Math.sin(t * 0.7 + seed));
            double angle = !orbit.containsKey(id) ? Math.atan2(pet.getZ() - p.z, pet.getX() - p.x)
                    : orbit.get(id) + (pause > ticks ? 0 : speed);
            orbit.put(id, angle);
            if (drone) {
                DroneMotion m = motion(id);
                if (Double.isNaN(m.lapStart) || angle - m.lapStart >= 2 * Math.PI) {
                    m.lapStart = angle;
                    newShape(m);
                }
                m.rx += (m.rxTarget - m.rx) * 0.03;
                m.rz += (m.rzTarget - m.rz) * 0.03;
                double wobble = 1 + 0.06 * Math.sin(t * 1.3 + seed * 2);
                double ex = Math.cos(angle) * m.rx * wobble, ez = Math.sin(angle) * m.rz * wobble;
                double ca = Math.cos(m.axis), sa = Math.sin(m.axis);
                double x = p.x + ex * ca - ez * sa, z = p.z + ex * sa + ez * ca;
                return new Vec3(x, faceSafe(player, m, x, p.y + 1.9 + bob + height(m), z), z);
            }
            double r = ANIMAL_ORBIT * (1 + 0.12 * Math.sin(angle * 2 + seed) + 0.06 * Math.sin(t * 1.3 + seed * 2));
            double x = p.x + Math.cos(angle) * r, z = p.z + Math.sin(angle) * r;
            return new Vec3(x, ground(level(player), x, p.y, z), z);
        }
        orbit.remove(id);
        double yaw = Math.toRadians(player.yBodyRot);
        double forwardX = -Math.sin(yaw), forwardZ = Math.cos(yaw);
        double rightX = -forwardZ, rightZ = forwardX;
        if (drone) {
            // It flies beside the owner (0.7 to the side), so it can go down past their shoulder.
            double h = height(motion(id));
            double x = p.x + rightX * 0.7 + forwardX * 0.2, z = p.z + rightZ * 0.7 + forwardZ * 0.2;
            return new Vec3(x, faceSafe(player, motion(id), x, p.y + 1.9 + bob + h, z), z);
        }
        double x = p.x - forwardX * 1.1 + rightX * 0.6, z = p.z - forwardZ * 1.1 + rightZ * 0.6;
        return new Vec3(x, ground(level(player), x, p.y, z), z);
    }

    private DroneMotion motion(UUID id) {
        return motion.computeIfAbsent(id, k -> {
            DroneMotion m = new DroneMotion();
            var random = java.util.concurrent.ThreadLocalRandom.current();
            m.nextHeight = ticks + random.nextInt(HEIGHT_MIN, HEIGHT_MAX + 1);
            m.nextRoll = ticks + random.nextInt(ROLL_MIN, ROLL_MAX + 1);
            return m;
        });
    }

    /**
     * The height y, unless that's in front of the owner's face (where they look, within about 70 degrees):
     * then above or below it, whichever side it came in nearer, kept until it's out of the way again, and
     * eased in towards the middle of their view so it swoops round rather than jumps.
     */
    private static double faceSafe(LivingEntity player, DroneMotion m, double x, double y, double z) {
        double dx = x - player.getX(), dz = z - player.getZ(), d = Math.sqrt(dx * dx + dz * dz);
        double yaw = Math.toRadians(player.getYHeadRot());
        double front = d < 1e-3 ? 1 : (-Math.sin(yaw) * dx + Math.cos(yaw) * dz) / d;
        double weight = Math.clamp((front - 0.3) / 0.35, 0, 1);
        double eye = player.getEyeY(), low = eye - FACE_BELOW, high = eye + FACE_ABOVE;
        if (weight == 0) {
            m.faceSide = 0;
            return y;
        }
        if (m.faceSide == 0) {
            m.faceSide = y >= (low + high) / 2 ? 1 : -1;
        }
        double safe = m.faceSide > 0 ? Math.max(y, high) : Math.min(y, low);
        weight = weight * weight * (3 - 2 * weight);
        return y + (safe - y) * weight;
    }

    /** The next lap's shape: a circle a bit wider or tighter than usual, or (one lap in two) an oval, turned any way. */
    private static void newShape(DroneMotion m) {
        var random = java.util.concurrent.ThreadLocalRandom.current();
        double r = DRONE_ORBIT * random.nextDouble(0.8, 1.25);
        if (random.nextBoolean()) {
            double stretch = random.nextDouble(1.25, 1.55);
            m.rxTarget = r * stretch;
            m.rzTarget = Math.max(0.7, r / stretch);
            m.axis = random.nextDouble(Math.PI);
        } else {
            m.rxTarget = r;
            m.rzTarget = r;
        }
    }

    /** The drone's height off the usual, easing to a new level every few seconds. */
    private double height(DroneMotion m) {
        if (ticks >= m.nextHeight) {
            var random = java.util.concurrent.ThreadLocalRandom.current();
            m.heightTarget = random.nextDouble(HEIGHT_LOW, HEIGHT_HIGH);
            m.nextHeight = ticks + random.nextInt(HEIGHT_MIN, HEIGHT_MAX + 1);
        }
        m.height += (m.heightTarget - m.height) * 0.04;
        return m.height;
    }

    /**
     * Leans the drone into its turns (turned: degrees it turned this tick) and now and then rolls it once
     * round, by its display's rotation, which the client glides to (two ticks per step, as for moving).
     */
    private void tilt(UUID id, Entity pet, float turned, boolean rolls) {
        if (SET_TRANSFORMATION == null || SET_DURATION == null || SET_DELAY == null
                || !(pet instanceof net.minecraft.world.entity.Display display)) {
            return;
        }
        DroneMotion m = motion(id);
        var random = java.util.concurrent.ThreadLocalRandom.current();
        double lean = Math.clamp(turned * BANK_PER_DEGREE, -BANK_MAX, BANK_MAX);
        m.bank += (lean - m.bank) * 0.2;
        double roll = 0;
        if (rolls && m.rollStart < 0 && ticks >= m.nextRoll) {
            m.rollStart = ticks;
            m.rollSign = random.nextBoolean() ? 1 : -1;
        }
        if (m.rollStart >= 0) {
            double f = (ticks - m.rollStart) / (double) ROLL_TICKS;
            if (f >= 1) {
                m.rollStart = -1;
                m.nextRoll = ticks + random.nextInt(ROLL_MIN, ROLL_MAX + 1);
            } else {
                roll = m.rollSign * 2 * Math.PI * f * f * (3 - 2 * f); // eased in and out
            }
        }
        float angle = (float) (m.bank + roll);
        if (Math.abs(angle - m.sentAngle) < 0.005) {
            return;
        }
        m.sentAngle = angle;
        // Round a nose-to-tail line (the display's z axis, the way the pet faces) ROLL_PIVOT above the
        // origin: turned by angle round that line, the drone ends up pivot - turned(pivot) away.
        org.joml.Quaternionf turn = new org.joml.Quaternionf().rotateZ(angle);
        org.joml.Quaternionf left = new org.joml.Quaternionf(turn).mul(DRONE_BASE);
        org.joml.Vector3f shift = new org.joml.Vector3f(0, ROLL_PIVOT, 0).sub(turn.transform(new org.joml.Vector3f(0, ROLL_PIVOT, 0)));
        try {
            SET_DELAY.invoke(display, 0);
            SET_DURATION.invoke(display, 2);
            SET_TRANSFORMATION.invoke(display, new com.mojang.math.Transformation(shift, left,
                    new org.joml.Vector3f(DRONE_SCALE, DRONE_SCALE, DRONE_SCALE), new org.joml.Quaternionf()));
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Leave it level.
        }
    }

    private static java.lang.reflect.Method displayMethod(String name, Class<?> parameter) {
        try {
            java.lang.reflect.Method m = net.minecraft.world.entity.Display.class.getDeclaredMethod(name, parameter);
            m.setAccessible(true);
            return m;
        } catch (ReflectiveOperationException | RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger("pets").info("Drone pets stay level: {}", e.toString());
            return null;
        }
    }

    /** The top of the ground near y at x, z (a block up to 4 below); y itself if there is none (flying). */
    private static double ground(ServerLevel level, double x, double y, double z) {
        BlockPos start = BlockPos.containing(x, y + 1, z);
        for (int dy = 0; dy <= 5; dy++) {
            BlockPos pos = start.below(dy);
            BlockState state = level.getBlockState(pos);
            var shape = state.getCollisionShape(level, pos);
            if (!shape.isEmpty()) {
                double top = pos.getY() + shape.max(Direction.Axis.Y);
                return top <= y + 1.0 ? top : y;
            }
        }
        return y;
    }

    private void follow(LivingEntity player, Entity pet, Kind kind) {
        Vec3 to = target(player, pet, kind);
        // A hopping rabbit is followed from where it would be on its path, below the hop.
        Vec3 from = pet.position().subtract(0, hopY.getOrDefault(player.getUUID(), 0.0), 0);
        // Close behind: most of the way there each tick, straight there when far (a teleport).
        Vec3 at = from.distanceToSqr(to) > 36 ? to : from.lerp(to, 0.4);
        // Circling, a pet keeps its heading while it pauses; otherwise it faces the way the player does.
        float yaw = orbit.containsKey(player.getUUID()) ? pet.getYRot() : player.yBodyRot;
        Vec3 step = at.subtract(from);
        // Animals face where they walk; drones too while circling.
        if ((kind.baby() != null || orbit.containsKey(player.getUUID())) && step.horizontalDistanceSqr() > 0.0004) {
            yaw = (float) Math.toDegrees(Math.atan2(-step.x, step.z));
        }
        float turned = net.minecraft.util.Mth.wrapDegrees(yaw - pet.getYRot());
        double up = kind.baby() == EntityTypes.RABBIT ? hop(player.getUUID(), pet, step) : 0;
        pet.snapTo(at.x, at.y + up, at.z, yaw, 0);
        if (kind.drone() != null) {
            tilt(player.getUUID(), pet, turned, kind.rolls());
        }
        sound(player, pet, kind, step);
        pet.setYHeadRot(yaw);
        pet.setYBodyRot(yaw);
        if (kind.baby() != null && pet instanceof AgeableMob mob && !mob.isBaby()) {
            mob.setAge(-24000);
        }
    }

    /**
     * A rabbit pet hops along instead of sitting (a NoAI rabbit never hops by itself): hop after hop
     * while it moves, now and then while the owner stands still. Each hop plays the vanilla hop
     * (entity event 1) and lifts it in an arc; returns how high above its path it is this tick.
     */
    private double hop(UUID id, Entity pet, Vec3 step) {
        long start = hopStart.getOrDefault(id, Long.MIN_VALUE / 2);
        long since = ticks - start;
        boolean moving = step.horizontalDistanceSqr() > 0.0004;
        if (since >= HOP_TICKS && (moving || since >= HOP_IDLE_EVERY)) {
            start = ticks;
            since = 0;
            hopStart.put(id, start);
            ((ServerLevel) pet.level()).broadcastEntityEvent(pet, (byte) 1);
        }
        double up = since < HOP_TICKS ? Math.sin(Math.PI * since / HOP_TICKS) * HOP_HEIGHT : 0;
        hopY.put(id, up);
        return up;
    }
}
