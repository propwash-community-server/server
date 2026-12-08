package community.propwash.limbodisplays;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.google.gson.Gson;
import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.slf4j.Logger;

/**
 * Text displays and a chat line with links on limbo. Limbo is PicoLimbo, which can't show entities or
 * send links, so the proxy does: when a player arrives on the server named in displays.json, it sends the
 * chat line and spawns each display there (client-side only, they are gone as soon as the player switches
 * servers, like the server's own entities). displays.json is written by the deploy from chat_links and
 * [[display]] in servers/limbo/server.toml. Text displays exist since 1.19.4; older
 * clients get none (limbo's welcome in chat still tells them what to do).
 */
@Plugin(id = "limbodisplays", name = "LimboDisplays", version = "1.0.0",
        description = "Text displays on limbo, sent by the proxy", authors = {"Propwash"},
        dependencies = {@Dependency(id = "packetevents")})
public final class LimboDisplays {
    // After the server's own join packets (login, chunks, position): PicoLimbo is done well within this.
    private static final long AFTER_ARRIVAL_MS = 1000;
    // PicoLimbo sends its welcome as the player spawns; this comes after it.
    private static final long CHAT_AFTER_ARRIVAL_MS = 500;
    // Far from anything PicoLimbo uses (the player is entity 1 there).
    private static final int FIRST_ENTITY_ID = 0x7F000000;

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDirectory;
    private Config config = new Config();

    @Inject
    public LimboDisplays(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    /** displays.json. */
    static final class Config {
        String server = "limbo";
        // A chat message on arrival, MiniMessage with links (PicoLimbo's own messages can't have any).
        String chat = "";
        List<Display> displays = new ArrayList<>();
    }

    /** One text display, as in the vanilla entity's NBT where the names match. */
    static final class Display {
        double x, y, z;
        float yaw, pitch;
        String text = "";  // MiniMessage
        String billboard = "fixed";  // fixed, vertical, horizontal, center
        String alignment = "center";  // center, left, right
        int line_width = 200;
        int background = 0x40000000;  // ARGB
        float scale = 1;
        boolean shadow, see_through;
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent event) {
        Path file = dataDirectory.resolve("displays.json");
        try {
            if (Files.exists(file)) {
                config = new Gson().fromJson(Files.readString(file), Config.class);
            }
            logger.info("{} text displays{} for {}", config.displays.size(), config.chat.isBlank() ? "" : " and a chat line", config.server);
        } catch (IOException | RuntimeException e) {
            logger.error("Can't read {}, no displays", file, e);
        }
    }

    @Subscribe
    public void onArrive(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        if (!on(player)) {
            return;
        }
        // The chat line first, just below PicoLimbo's welcome and above crossserver's reason (which waits 1 s).
        if (!config.chat.isBlank()) {
            Component chat = MiniMessage.miniMessage().deserialize(config.chat);
            proxy.getScheduler().buildTask(this, () -> {
                if (on(player)) {
                    player.sendMessage(chat);
                }
            }).delay(CHAT_AFTER_ARRIVAL_MS, TimeUnit.MILLISECONDS).schedule();
        }
        if (!config.displays.isEmpty()) {
            proxy.getScheduler().buildTask(this, () -> {
                if (on(player)) {
                    send(player);
                }
            }).delay(AFTER_ARRIVAL_MS, TimeUnit.MILLISECONDS).schedule();
        }
    }

    private boolean on(Player player) {
        return player.getCurrentServer().map(s -> s.getServerInfo().getName().equals(config.server)).orElse(false);
    }

    private void send(Player player) {
        ClientVersion version = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
        if (version == null || version.isOlderThan(ClientVersion.V_1_19_4)) {
            return;
        }
        // 1.20.2 added the position/rotation interpolation duration (index 10); before it, the rest is one lower.
        int shift = version.isOlderThan(ClientVersion.V_1_20_2) ? -1 : 0;
        int id = FIRST_ENTITY_ID;
        for (Display d : config.displays) {
            id++;
            try {
                PacketEvents.getAPI().getPlayerManager().sendPacket(player, new WrapperPlayServerSpawnEntity(
                        id, Optional.of(UUID.randomUUID()), EntityTypes.TEXT_DISPLAY, new Vector3d(d.x, d.y, d.z),
                        d.pitch, d.yaw, d.yaw, 0, Optional.empty()));
                PacketEvents.getAPI().getPlayerManager().sendPacket(player, new WrapperPlayServerEntityMetadata(id, metadata(d, shift)));
            } catch (RuntimeException e) {
                logger.warn("Can't send limbo display {} to {} ({})", id - FIRST_ENTITY_ID, player.getUsername(),
                        version.getReleaseName(), e);
                return;
            }
        }
    }

    // Indices from the 26.3 protocol (minecraft.wiki, Entity metadata): Display 8-22, Text Display 23-27.
    private static List<EntityData<?>> metadata(Display d, int shift) {
        Component text = MiniMessage.miniMessage().deserialize(d.text);
        byte flags = (byte) ((d.shadow ? 0x01 : 0) | (d.see_through ? 0x02 : 0)
                | (d.alignment.equals("left") ? 0x08 : d.alignment.equals("right") ? 0x10 : 0));
        List<EntityData<?>> data = new ArrayList<>();
        data.add(new EntityData<>(12 + shift, EntityDataTypes.VECTOR3F, new Vector3f(d.scale, d.scale, d.scale)));
        data.add(new EntityData<>(15 + shift, EntityDataTypes.BYTE, billboard(d.billboard)));
        data.add(new EntityData<>(23 + shift, EntityDataTypes.ADV_COMPONENT, text));
        data.add(new EntityData<>(24 + shift, EntityDataTypes.INT, d.line_width));
        data.add(new EntityData<>(25 + shift, EntityDataTypes.INT, d.background));
        data.add(new EntityData<>(27 + shift, EntityDataTypes.BYTE, flags));
        return data;
    }

    private static byte billboard(String name) {
        return switch (name) {
            case "vertical" -> 1;
            case "horizontal" -> 2;
            case "center" -> 3;
            default -> 0;
        };
    }
}
