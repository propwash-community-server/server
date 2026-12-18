package community.propwash.spectate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.BlankFormat;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/** A sidebar for one player, sent as packets: the server's own scoreboard is shared by everyone. */
final class Sidebar {
    private static final String NAME = "spectate";
    private static final Scoreboard BOARD = new Scoreboard();
    private static final Map<UUID, Shown> SHOWN = new HashMap<>();

    private record Shown(Component title, List<Component> lines) {
    }

    private Sidebar() {
    }

    /** Only sends what changed. */
    static void show(ServerPlayer player, Component title, List<Component> lines) {
        Shown before = SHOWN.put(player.getUUID(), new Shown(title, lines));
        if (before == null) {
            player.connection.send(new ClientboundSetObjectivePacket(objective(title), ClientboundSetObjectivePacket.METHOD_ADD));
            player.connection.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, objective(title)));
        } else if (!before.title.equals(title)) {
            player.connection.send(new ClientboundSetObjectivePacket(objective(title), ClientboundSetObjectivePacket.METHOD_CHANGE));
        }
        int old = before == null ? 0 : before.lines.size();
        for (int i = 0; i < lines.size(); i++) {
            // The number is the place from the bottom: another one for all if there are more or fewer.
            if (old != lines.size() || !before.lines.get(i).equals(lines.get(i))) {
                player.connection.send(new ClientboundSetScorePacket("l" + i, NAME, lines.size() - i, Optional.of(lines.get(i)), Optional.empty()));
            }
        }
        for (int i = lines.size(); i < old; i++) {
            player.connection.send(new ClientboundResetScorePacket("l" + i, NAME));
        }
    }

    static void hide(ServerPlayer player) {
        if (SHOWN.remove(player.getUUID()) != null) {
            player.connection.send(new ClientboundSetObjectivePacket(objective(Component.empty()), ClientboundSetObjectivePacket.METHOD_REMOVE));
        }
    }

    private static Objective objective(Component title) {
        return new Objective(BOARD, NAME, ObjectiveCriteria.DUMMY, title, ObjectiveCriteria.RenderType.INTEGER, false, BlankFormat.INSTANCE);
    }
}
