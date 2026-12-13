package community.propwash.worlds;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import xyz.nucleoid.fantasy.Fantasy;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import xyz.nucleoid.fantasy.RuntimeClockManager;
import xyz.nucleoid.fantasy.RuntimeLevelConfig;
import xyz.nucleoid.fantasy.RuntimeLevelHandle;

/**
 * worlds:random, a creative world on amplified terrain with a new seed every random.interval-hours
 * (at whole multiples of it in UTC: 00:00, 04:00, ... for 4). The random.spawn-size square around
 * 0 0 is a Flan admin claim (nobody builds there; random-claim.json), outside it anyone builds, inside
 * the random.border. Every reset: a countdown for the players in it, then they wait in the lobby for
 * the few seconds the swap takes and come back to the new world's spawn platform.
 *
 * The next world comes ready-made from random.next when there is one (a folder with world/, the
 * chunks of a vanilla amplified overworld, its seed in seed and a file ready once it's complete;
 * mc-random-pregen makes it), else it's generated as players get there. Its folder
 * (world/dimensions/worlds/random) keeps random.properties: seed, generation and when it was made.
 * Players who log in there after a reset (their spot is from the old world) start on the spawn platform.
 *
 * Its own clock runs (the maps' stands still), night six times as fast as day.
 *
 * /random: to its spawn; /random rtp: a random spot (datapack function random:rtp/start, which the
 * server's /rtp also runs there); /random info; /random reset [now] (propwash.worlds.random.reset).
 */
final class RandomWorld {
    static final String NAME = "random";
    static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("worlds", NAME));
    private static final String RESET = "propwash.worlds.random.reset";
    private static final int[] WARNINGS = {600, 300, 120, 60, 30, 10, 5, 4, 3, 2, 1};
    private static final float NIGHT_RATE = 6f;
    private static final List<String> CHUNKS = List.of("region", "entities", "poi");

    // config/worlds.properties, random.*
    static volatile boolean enabled;
    static volatile int intervalHours = 3;
    static volatile int spawnSize = 400;
    static volatile int border = 4000;
    static volatile Path next;

    private static RuntimeLevelHandle handle;
    private static long seed;
    private static long generation;
    private static long createdAt;
    private static BlockPos spawn;

    /** The reset in progress: null when there's none. */
    private static Reset reset;
    private static long nextReset;
    private static long lastWarning = -1;

    private RandomWorld() {
    }

    static void readConfig(Properties p) {
        enabled = Boolean.parseBoolean(p.getProperty("random.enabled", "false").trim());
        intervalHours = Math.max(1, Integer.parseInt(p.getProperty("random.interval-hours", "4").trim()));
        spawnSize = Math.max(16, Integer.parseInt(p.getProperty("random.spawn-size", "400").trim()));
        border = Math.max(spawnSize + 64, Integer.parseInt(p.getProperty("random.border", "4000").trim()));
        String n = p.getProperty("random.next", "").trim();
        next = n.isEmpty() ? null : Path.of(n);
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(RandomWorld::tick);
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, from, to) -> {
            // LuckPerms' world context changed: WorldEdit's commands come and go with it.
            player.level().getServer().getCommands().sendCommands(player);
            if (to.dimension().equals(KEY)) {
                welcome(player);
            }
        });
        ServerPlayConnectionEvents.JOIN.register((listener, sender, server) -> {
            ServerPlayer player = listener.getPlayer();
            boolean here = player.level().dimension().equals(KEY);
            String tag = "worlds.random." + generation;
            if (here && handle != null && !player.entityTags().contains(tag)) {
                toSpawn(player);
            } else if (here) {
                welcome(player);
            }
            player.entityTags().stream().filter(t -> t.startsWith("worlds.random.")).toList().forEach(player::removeTag);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> {
            ServerPlayer player = listener.getPlayer();
            if (player.level().dimension().equals(KEY)) {
                player.addTag("worlds.random." + generation);
            }
        });
        // Drones there can't be broken by fire, lava, mobs or other players (whoever placed one picks it up).
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (level.dimension().equals(KEY) && "propwash:drone".equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString())) {
                entity.setPermanentlyInvulnerable(true);
            }
        });
    }

    static void commands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal(NAME)
                .requires(s -> enabled)
                .executes(RandomWorld::go)
                .then(Commands.literal("rtp").executes(RandomWorld::rtp))
                .then(Commands.literal("info").executes(RandomWorld::info))
                .then(Commands.literal("reset").requires(s -> Worlds.allowed(s, RESET))
                        .executes(ctx -> startReset(ctx, false))
                        .then(Commands.literal("now").executes(ctx -> startReset(ctx, true)))));
    }

    private static Path folder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("dimensions").resolve("worlds").resolve(NAME);
    }

    private static long period() {
        return intervalHours * 3600_000L;
    }

    /** The next whole multiple of the interval (UTC) after t. */
    private static long boundaryAfter(long t) {
        return (t / period() + 1) * period();
    }

    // --- start ---

    /** On server start: the world as it was, or a new one if there's none or a reset was missed while down. */
    static void start(MinecraftServer server) {
        if (!enabled) {
            return;
        }
        Path dir = folder(server);
        Properties p = new Properties();
        Path file = dir.resolve("random.properties");
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                p.load(in);
            } catch (IOException e) {
                Worlds.LOGGER.warn("Couldn't read {}", file, e);
            }
        }
        long now = System.currentTimeMillis();
        try {
            seed = Long.parseLong(p.getProperty("seed"));
            generation = Long.parseLong(p.getProperty("generation", "0"));
            createdAt = Long.parseLong(p.getProperty("created", "0"));
        } catch (NumberFormatException e) {
            createdAt = 0;
        }
        if (createdAt == 0 || boundaryAfter(createdAt) <= now) {
            // Nobody's in it yet: no countdown.
            Worlds.LOGGER.info("Random world: none yet or a reset was due while the server was down; making a new one");
            if (!deleteFolder(dir)) {
                return;
            }
            create(server);
        } else {
            open(server);
            Worlds.LOGGER.info("Random world: generation {}, seed {}", generation, seed);
        }
        nextReset = boundaryAfter(now);
    }

    // --- the world ---

    private static ChunkGenerator amplified(MinecraftServer server) {
        WorldPreset preset = server.registryAccess().lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.AMPLIFIED).value();
        return preset.overworld().orElseThrow().generator();
    }

    /** A seed whose spawn (0 0 and 8 blocks around it) is not ocean or river, from the biome noise alone. */
    private static long drySeed(MinecraftServer server) {
        SecureRandom random = new SecureRandom();
        ChunkGenerator generator = amplified(server);
        long candidate = random.nextLong();
        for (int i = 0; i < 100 && !dry(server, generator, candidate); i++) {
            candidate = random.nextLong();
        }
        return candidate;
    }

    private static boolean dry(MinecraftServer server, ChunkGenerator generator, long candidate) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) {
            return true;
        }
        RandomState state = RandomState.create(server.registryAccess().lookupOrThrow(Registries.NOISE), candidate,
                noise.generatorSettings().value());
        BiomeResolver biomes = generator.getBiomeSource().createUncachedResolver(state);
        // Quart (4-block) coordinates, at sea level.
        for (int[] at : new int[][] {{0, 0}, {-2, -2}, {-2, 2}, {2, -2}, {2, 2}}) {
            Holder<Biome> biome = biomes.getNoiseBiome(at[0], 63 >> 2, at[1]);
            if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_RIVER)) {
                return false;
            }
        }
        return true;
    }

    private static Holder<DimensionType> overworldType(MinecraftServer server) {
        return server.overworld().dimensionTypeRegistration();
    }

    private static void open(MinecraftServer server) {
        RuntimeLevelConfig config = new RuntimeLevelConfig()
                .setSeed(seed)
                .setDimensionType(overworldType(server))
                .setGenerator(amplified(server))
                .mirrorOverworldGameState()
                // A clock of its own that runs (freestyle's maps stand still: advance_time false), from morning.
                .setMirrorOverworldClocks(false)
                .setShouldTickTime(true)
                .setClockManagerConstructor((states, advance) -> new RuntimeClockManager(states, () -> true))
                .setClockTime(WorldClocks.OVERWORLD, 1000);
        handle = Fantasy.get(server).getOrOpenPersistentLevel(KEY.identifier(), config);
        ServerLevel level = handle.asLevel();
        level.getWorldBorder().setCenter(0, 0);
        level.getWorldBorder().setSize(border);
        spawn = platform(level);
    }

    /** A new world in the (empty) folder: the ready-made one if there is one, its claim, then open it. */
    private static void create(MinecraftServer server) {
        Path dir = folder(server);
        boolean pregenerated = false;
        seed = drySeed(server);
        try {
            Files.createDirectories(dir);
            Path ready = next == null ? null : next.resolve("ready");
            if (ready != null && Files.exists(ready)) {
                long nextSeed = Long.parseLong(Files.readString(next.resolve("seed")).trim());
                Path chunks = next.resolve("world/dimensions/minecraft/overworld");
                for (String part : CHUNKS) {
                    if (Files.isDirectory(chunks.resolve(part))) {
                        Files.move(chunks.resolve(part), dir.resolve(part), StandardCopyOption.ATOMIC_MOVE);
                    }
                }
                // mc-random-pregen makes the next one once this is gone.
                Files.delete(ready);
                seed = nextSeed;
                pregenerated = true;
            }
        } catch (IOException | RuntimeException e) {
            Worlds.LOGGER.warn("Couldn't take the ready-made world from {}; generating as players go", next, e);
            for (String part : CHUNKS) {
                deleteTree(dir.resolve(part));
            }
            seed = drySeed(server);
        }
        generation++;
        createdAt = System.currentTimeMillis();
        try {
            writeClaim(dir);
            Properties p = new Properties();
            p.setProperty("seed", Long.toString(seed));
            p.setProperty("generation", Long.toString(generation));
            p.setProperty("created", Long.toString(createdAt));
            p.setProperty("pregenerated", Boolean.toString(pregenerated));
            try (OutputStream out = Files.newOutputStream(dir.resolve("random.properties"))) {
                p.store(out, "worlds:random (mods/worlds); made " + Instant.ofEpochMilli(createdAt));
            }
        } catch (IOException e) {
            Worlds.LOGGER.warn("Couldn't write the random world's claim or properties", e);
        }
        open(server);
        Worlds.LOGGER.info("Random world: generation {}, seed {}, {}", generation, seed,
                pregenerated ? "pre-generated" : "generated as players go");
        try {
            Files.writeString(server.getServerDirectory().resolve("logs").resolve("random-seeds.log"),
                    Instant.ofEpochMilli(createdAt) + "  " + seed + "  " + (pregenerated ? "pre-generated" : "generated on the go") + "\n",
                    StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException e) {
            Worlds.LOGGER.warn("Couldn't log the seed", e);
        }
    }

    /** Flan's admin claim over the spawn square, read when Flan opens the world's claims. */
    private static void writeClaim(Path dir) throws IOException {
        String template;
        try (InputStream in = RandomWorld.class.getResourceAsStream("/random-claim.json")) {
            template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        int half = spawnSize / 2;
        String claim = template.replace("\"@ID@\"", "\"" + UUID.randomUUID() + "\"")
                .replace("\"@POS@\"", "[" + -half + ", " + (spawnSize - half - 1) + ", " + -half + ", " + (spawnSize - half - 1) + ", -64]");
        Path claims = dir.resolve("data").resolve("claims");
        Files.createDirectories(claims);
        Files.writeString(claims.resolve("!AdminClaims.json"), "[" + claim + "]");
    }

    /** A 5x5 smooth stone platform on the surface at 0 0 with a drone workbench, once per world. */
    private static BlockPos platform(ServerLevel level) {
        level.getChunk(0, 0);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
        BlockPos at = new BlockPos(0, y, 0);
        if (level.getBlockState(at.below()).is(Blocks.SMOOTH_STONE) && level.getBlockState(at.east(2)).getBlock() != Blocks.AIR) {
            // Built already (the world was opened before): stand on it.
            return at;
        }
        // Planted on the ground below whatever's there: the top of a tree would leave it floating.
        for (BlockPos p : BlockPos.betweenClosed(-2, y, -2, 2, y + 4, 2)) {
            level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
        }
        for (BlockPos p : BlockPos.betweenClosed(-2, y - 1, -2, 2, y - 1, 2)) {
            level.setBlockAndUpdate(p, Blocks.SMOOTH_STONE.defaultBlockState());
        }
        Block workbench = BuiltInRegistries.BLOCK.getValue(Identifier.parse("propwash:drone_workbench"));
        if (workbench != Blocks.AIR) {
            level.setBlockAndUpdate(at.east(2), workbench.defaultBlockState());
        }
        return at;
    }

    // --- players ---

    private static MutableComponent prefix() {
        return Component.literal("[Propwash] ").withStyle(s -> s.withColor(0xFFBB00).withBold(true));
    }

    private static void welcome(ServerPlayer player) {
        player.sendSystemMessage(prefix().append(Component.literal("Random amplified seed! You can build outside of "
                + spawnSize + "x" + spawnSize + " around spawn. New world every " + intervalHours + " hours, next in "
                + until(nextReset) + ". /random rtp: a random spot.").withStyle(s -> s.withBold(false).withColor(ChatFormatting.GRAY))));
    }

    private static String until(long at) {
        long s = Math.max(0, (at - System.currentTimeMillis()) / 1000);
        if (s >= 3600) {
            return (s / 3600) + " h " + (s % 3600 / 60) + " min";
        }
        return s >= 60 ? (s / 60) + " min" : s + " s";
    }

    private static void toSpawn(ServerPlayer player) {
        if (handle == null) {
            return;
        }
        ServerLevel level = handle.asLevel();
        BlockPos at = spawn == null ? platform(level) : spawn;
        player.teleportTo(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, Set.of(), -90, 0, true);
    }

    private static int go(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("Only players can go to the random world."));
            return 0;
        }
        if (handle == null) {
            ctx.getSource().sendFailure(Component.literal("The random world is being made, try again in a few seconds."));
            return 0;
        }
        toSpawn(player);
        return 1;
    }

    private static int rtp(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null || handle == null) {
            return 0;
        }
        if (!player.level().dimension().equals(KEY)) {
            toSpawn(player);
        }
        MinecraftServer server = ctx.getSource().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                "execute as " + player.getStringUUID() + " in worlds:random run function random:rtp/start");
        return 1;
    }

    private static int info(CommandContext<CommandSourceStack> ctx) {
        String text = handle == null ? "No random world right now."
                : "Random world " + generation + ", seed " + seed + ", made " + Instant.ofEpochMilli(createdAt)
                        + "; next one in " + until(nextReset) + ".";
        ctx.getSource().sendSuccess(() -> Component.literal(text).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int startReset(CommandContext<CommandSourceStack> ctx, boolean now) {
        if (reset != null) {
            ctx.getSource().sendFailure(Component.literal("A reset is already under way."));
            return 0;
        }
        if (now) {
            reset = new Reset();
        } else {
            nextReset = System.currentTimeMillis() + WARNINGS[0] * 1000L + 999;
            lastWarning = -1;
        }
        Worlds.LOGGER.info("{} started a random world reset{}", ctx.getSource().getTextName(), now ? " (now)" : "");
        ctx.getSource().sendSuccess(() -> Component.literal(now ? "Resetting the random world now."
                : "The random world resets in " + until(nextReset) + ".").withStyle(ChatFormatting.GRAY), true);
        return 1;
    }

    private static void say(MinecraftServer server, String text) {
        if (handle == null) {
            return;
        }
        Component message = Component.literal("[Reset] ").withStyle(s -> s.withColor(ChatFormatting.GOLD).withBold(true))
                .append(Component.literal(text).withStyle(s -> s.withColor(ChatFormatting.YELLOW).withBold(false)));
        for (ServerPlayer p : handle.asLevel().players()) {
            p.sendSystemMessage(message);
        }
    }

    // --- the reset ---

    private static void tick(MinecraftServer server) {
        if (!enabled || nextReset == 0) {
            return;
        }
        if (handle != null && server.getTickCount() % 20 == 0) {
            nightRate(server, handle.asLevel());
        }
        if (reset != null) {
            reset.step(server);
            return;
        }
        // Whole seconds left: every one of them comes up in some tick.
        long left = (nextReset - System.currentTimeMillis() + 999) / 1000;
        if (left != lastWarning) {
            lastWarning = left;
            for (int w : WARNINGS) {
                if (left == w) {
                    long n = w >= 60 ? w / 60 : w;
                    say(server, "This world resets in " + n + (w >= 60 ? " minute" : " second") + (n == 1 ? "" : "s")
                            + ", everything built here goes!");
                }
            }
        }
        if (left <= 0) {
            reset = new Reset();
        }
    }

    /** Night (13000 to 23000 of the day) goes by NIGHT_RATE times as fast as the rest of the day. */
    private static void nightRate(MinecraftServer server, ServerLevel level) {
        Holder<WorldClock> clock = server.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD);
        ServerClockManager clocks = level.clockManager();
        long time = clocks.getInstance(clock).totalTicks() % 24000;
        float rate = time >= 13000 && time < 23000 ? NIGHT_RATE : 1f;
        if (clocks.getInstance(clock).rate() != rate) {
            clocks.setRate(clock, rate);
        }
    }

    /** One reset, a step a tick: players out, the old world deleted, the new one made, players back. */
    private static final class Reset {
        private int stage;
        private int waited;
        private final Set<UUID> players = new HashSet<>();

        void step(MinecraftServer server) {
            switch (stage) {
                case 0 -> {
                    if (handle != null) {
                        ServerLevel lobby = server.overworld();
                        BlockPos at = lobby.getRespawnData().pos();
                        for (ServerPlayer p : List.copyOf(handle.asLevel().players())) {
                            players.add(p.getUUID());
                            p.sendSystemMessage(prefix().append(Component.literal("Making the new world, you'll be back in a moment...")
                                    .withStyle(s -> s.withBold(false).withColor(ChatFormatting.GRAY))));
                            p.teleportTo(lobby, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, Set.of(), p.getYRot(), p.getXRot(), true);
                        }
                        handle.delete();
                        handle = null;
                    }
                    stage = 1;
                }
                case 1 -> {
                    // Fantasy deletes it within a few ticks.
                    if (server.getLevel(KEY) != null && waited++ < 200) {
                        return;
                    }
                    if (server.getLevel(KEY) != null) {
                        Worlds.LOGGER.error("Random world: the old world didn't close; reset abandoned until the next one");
                        finish(server, false);
                        return;
                    }
                    if (!deleteFolder(folder(server))) {
                        finish(server, false);
                        return;
                    }
                    create(server);
                    finish(server, true);
                }
                default -> {
                }
            }
        }

        private void finish(MinecraftServer server, boolean ok) {
            reset = null;
            nextReset = boundaryAfter(System.currentTimeMillis());
            lastWarning = -1;
            for (UUID id : players) {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                if (p != null && ok) {
                    toSpawn(p);
                }
            }
        }
    }

    /** The old world's folder out of the way at once (a rename), deleted in the background. */
    private static boolean deleteFolder(Path dir) {
        if (!Files.exists(dir)) {
            return true;
        }
        Path old = dir.resolveSibling(NAME + "-old-" + System.currentTimeMillis());
        try {
            Files.move(dir, old, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Worlds.LOGGER.error("Couldn't move {} away; no new random world", dir, e);
            return false;
        }
        Thread t = new Thread(() -> deleteTree(old), "worlds-random-delete");
        t.setDaemon(true);
        t.start();
        return true;
    }

    private static void deleteTree(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            Worlds.LOGGER.warn("Couldn't delete {}", dir, e);
        }
    }
}
