package community.propwash.crossserver;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

/**
 * Staff /spectate <player> (propwash.spectate) across servers; [AFK] as if they stood still (Afk). The spectating
 * itself is mods/spectate on each server, asked over rcon (spectatefor). For someone on another server, the staff
 * member's server puts a mannequin in their place, the other expects them, and they're moved there as a spectator;
 * they follow when that player changes servers, and come back to where they were when they stop.
 *
 * <p>Meanwhile the tab list (TAB placeholders %propwash-server% and %propwash-map%) keeps them on the server they
 * were on, and NetworkJoinMessages doesn't announce the moves.
 */
final class Spectate {
    private static final String PERMISSION = "propwash.spectate";
    private static final String USAGE = "Usage: /spectate <player>, then /spectate or sneak to stop.";
    /** What mods/spectate says over a player's connection: start, stop or moved. */
    private static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.create("propwash", "spectate");
    private static final String SERVER = "%propwash-server%";
    private static final String MAP = "%propwash-map%";

    private static final class Session {
        final UUID staff;
        /** Where they were, and their mannequin is. */
        final String home;
        UUID target;
        /** Where they are or are being moved to. */
        String at;
        /** On their way back. */
        boolean returning;

        Session(UUID staff, String home) {
            this.staff = staff;
            this.home = home;
            this.at = home;
        }
    }

    private final ProxyServer proxy;
    private final Object plugin;
    private final Logger logger;
    private final Afk.Console console;
    private final BiPredicate<Player, Player> visible;
    private final Afk afk;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    Spectate(ProxyServer proxy, Object plugin, Logger logger, Afk.Console console, BiPredicate<Player, Player> visible, Afk afk) {
        this.proxy = proxy;
        this.plugin = plugin;
        this.logger = logger;
        this.console = console;
        this.visible = visible;
        this.afk = afk;
    }

    void register() {
        proxy.getCommandManager().register(proxy.getCommandManager().metaBuilder("spectate").plugin(plugin).build(),
                new SimpleCommand() {
                    @Override
                    public void execute(Invocation invocation) {
                        if (invocation.source() instanceof Player player) {
                            async(() -> command(player, invocation.arguments()));
                        }
                    }

                    @Override
                    public boolean hasPermission(Invocation invocation) {
                        return invocation.source().hasPermission(PERMISSION);
                    }

                    @Override
                    public List<String> suggest(Invocation invocation) {
                        if (!(invocation.source() instanceof Player player) || invocation.arguments().length > 1) {
                            return List.of();
                        }
                        String prefix = invocation.arguments().length == 0 ? "" : invocation.arguments()[0].toLowerCase();
                        return proxy.getAllPlayers().stream().filter(p -> !p.equals(player) && visible.test(player, p))
                                .map(Player::getUsername).filter(n -> n.toLowerCase().startsWith(prefix)).sorted().toList();
                    }
                });
        proxy.getChannelRegistrar().register(CHANNEL);
        proxy.getEventManager().register(plugin, this);
        // As in Afk: TAB forgets placeholders when it loads again.
        if (proxy.getPluginManager().isLoaded("tab")) {
            registerPlaceholders();
            var events = me.neznamy.tab.api.TabAPI.getInstance().getEventBus();
            if (events != null) {
                events.register(me.neznamy.tab.api.event.plugin.TabLoadEvent.class, e -> registerPlaceholders());
            }
        }
    }

    private void registerPlaceholders() {
        var placeholders = me.neznamy.tab.api.TabAPI.getInstance().getPlaceholderManager();
        placeholders.registerPlayerPlaceholder(SERVER, 500, p -> shownServer(p.getUniqueId()));
        // The server whose map the tab list names: none while spectating, when the map is the other player's.
        placeholders.registerPlayerPlaceholder(MAP, 500, p -> sessions.containsKey(p.getUniqueId()) ? "" : shownServer(p.getUniqueId()));
    }

    private String shownServer(UUID id) {
        Session session = sessions.get(id);
        return session != null ? session.home : proxy.getPlayer(id).map(Spectate::server).orElse("");
    }

    private static String server(Player player) {
        return player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
    }

    private void command(Player staff, String[] args) {
        Session session = sessions.get(staff.getUniqueId());
        if (args.length == 0 && session != null) {
            stop(staff, session);
            return;
        }
        if (args.length != 1) {
            fail(staff, USAGE);
            return;
        }
        Player target = proxy.getPlayer(args[0]).filter(p -> visible.test(staff, p) && p.getCurrentServer().isPresent()).orElse(null);
        if (target == null || target.equals(staff)) {
            fail(staff, target == null ? args[0] + " isn't online." : "That's you.");
            return;
        }
        if (sessions.containsKey(target.getUniqueId())) {
            fail(staff, target.getUsername() + " is spectating someone.");
            return;
        }
        boolean started = session == null;
        if (started) {
            session = new Session(staff.getUniqueId(), server(staff));
        }
        go(staff, session, target, started);
    }

    /** To where the target is, or, already there, just looking through them. */
    private void go(Player staff, Session session, Player target, boolean started) {
        synchronized (session) {
            String from = server(staff);
            String to = server(target);
            String name = staff.getUsername();
            session.target = target.getUniqueId();
            if (from.equals(to)) {
                String answer = ask(to, "start " + name + " " + target.getUsername());
                if (answer != null) {
                    fail(staff, answer);
                } else if (started) {
                    begin(session);
                }
                return;
            }
            // The other server first: one without mods/spectate (limbo) ends it here.
            String answer = ask(to, "expect " + name + " " + target.getUsername() + (to.equals(session.home) ? " home" : " away"));
            if (answer == null && from.equals(session.home)) {
                answer = ask(from, "leave " + name);
            }
            if (answer != null) {
                fail(staff, answer);
                if (!started) {
                    stop(staff, session);
                }
                return;
            }
            logger.info("{} spectates {} on {} from {}", name, target.getUsername(), to, session.home);
            if (started) {
                begin(session);
            }
            session.returning = false;
            move(staff, session, to);
        }
    }

    private void begin(Session session) {
        sessions.put(session.staff, session);
        afk.hold(session.staff);
    }

    private void stop(Player staff, Session session) {
        String at = server(staff);
        if (!at.equals(session.home)) {
            home(staff, session);
        } else if (ask(at, "stop " + staff.getUsername()) != null) {
            over(session);
        }
    }

    private void home(Player staff, Session session) {
        synchronized (session) {
            if (!session.returning) {
                session.returning = true;
                move(staff, session, session.home);
            }
        }
    }

    private void move(Player staff, Session session, String to) {
        session.at = to;
        silent(staff);
        var server = proxy.getServer(to).orElse(null);
        if (server == null) {
            return;
        }
        staff.createConnectionRequest(server).connect().whenComplete((result, error) -> {
            if (error == null && result.isSuccessful()) {
                return;
            }
            fail(staff, "Couldn't move you to " + to + ".");
            async(() -> {
                ask(to, "stop " + staff.getUsername()); // no longer expected there
                session.at = server(staff);
                if (session.returning || !staff.isActive()) {
                    over(session);
                    forget(session);
                    ask(session.at, "stop " + staff.getUsername());
                } else {
                    stop(staff, session);
                }
            });
        });
    }

    private void over(Session session) {
        if (sessions.remove(session.staff, session)) {
            afk.release(session.staff);
        }
    }

    /** Their mannequin goes: they won't be back for it. */
    private void forget(Session session) {
        async(() -> ask(session.home, "forget " + session.staff));
    }

    @Subscribe
    public void onMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CHANNEL)) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection connection)) {
            return; // a client can't say this
        }
        Player staff = connection.getPlayer();
        byte[] data = event.getData();
        // A string: its length (one byte, these are short), then itself.
        String what = data.length < 2 ? "" : new String(data, 1, data.length - 1, StandardCharsets.UTF_8);
        Session session = sessions.get(staff.getUniqueId());
        String at = connection.getServerInfo().getName();
        switch (what) {
            case "start" -> {
                if (session == null) {
                    begin(new Session(staff.getUniqueId(), at)); // the server's own /spectate
                }
            }
            case "stop" -> {
                if (session != null && at.equals(session.home)) {
                    over(session);
                } else if (session != null) {
                    home(staff, session);
                }
            }
            case "moved" -> {
                if (session != null) {
                    over(session);
                    if (!at.equals(session.home)) {
                        forget(session);
                    }
                }
            }
            default -> logger.warn("Spectate: unknown message {}", what);
        }
    }

    @Subscribe
    public void onArrive(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        String at = server(player);
        Session own = sessions.get(player.getUniqueId());
        if (own != null) {
            if (at.equals(own.home) && own.returning) {
                over(own);
            } else if (!at.equals(own.at)) {
                // /server, /hub, kicked to the hub, ...
                over(own);
                if (!at.equals(own.home)) {
                    forget(own);
                }
            }
        }
        for (Session session : sessions.values()) {
            if (player.getUniqueId().equals(session.target) && !session.returning && !at.equals(session.at)) {
                proxy.getPlayer(session.staff).ifPresent(staff -> async(() -> {
                    if (visible.test(staff, player)) {
                        go(staff, session, player, false);
                    } else {
                        stop(staff, session);
                    }
                }));
            }
        }
    }

    @Subscribe
    public void onLeave(DisconnectEvent event) {
        Session session = sessions.remove(event.getPlayer().getUniqueId());
        if (session != null) {
            afk.release(session.staff);
            forget(session);
        }
    }

    /** Why not, or null when the server did it. */
    private String ask(String server, String command) {
        try {
            String answer = console.run(server, "spectatefor " + command).strip();
            return answer.equals("ok") ? null : answer.startsWith("Unknown") || answer.startsWith("Incorrect") || answer.isEmpty()
                    ? "You can't spectate on " + server + "." : answer;
        } catch (IOException e) {
            logger.warn("Spectate: {} doesn't answer", server, e);
            return server + " doesn't answer.";
        }
    }

    private void async(Runnable task) {
        proxy.getScheduler().buildTask(plugin, task).schedule();
    }

    private static void fail(Player player, String text) {
        player.sendMessage(Component.text(text, NamedTextColor.RED));
    }

    /** No "arrived from" message for the next moment (NetworkJoinMessages asks for this permission). */
    private void silent(Player player) {
        if (proxy.getPluginManager().isLoaded("networkjoinmessages") && proxy.getPluginManager().isLoaded("luckperms")) {
            Silence.of(player.getUniqueId());
        }
    }

    /** Apart, so nothing loads LuckPerms' API when it isn't there. */
    private static final class Silence {
        static void of(UUID id) {
            var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(id);
            if (user != null) {
                // Not saved. Temporary, which comes before the permanent "false" mods/vanish leaves on staff.
                user.transientData().add(net.luckperms.api.node.types.PermissionNode.builder("networkjoinmessages.silent")
                                .value(true).expiry(Duration.ofSeconds(15)).build(),
                        net.luckperms.api.model.data.TemporaryNodeMergeStrategy.REPLACE_EXISTING_IF_DURATION_LONGER);
            }
        }
    }
}
