package community.propwash.spectate;

import community.propwash.spectate.mixin.LapTrackerAccessor;
import de.lardtom.propwash.drone.DronePiloting;
import de.lardtom.propwash.drone.QuadcopterEntity;
import de.lardtom.propwash.race.CourseElement;
import de.lardtom.propwash.race.CourseLaps;
import de.lardtom.propwash.race.CourseRegistry;
import de.lardtom.propwash.race.EntryGhost;
import de.lardtom.propwash.race.GateEntity;
import de.lardtom.propwash.race.GateGeometry;
import de.lardtom.propwash.race.GateMounting;
import de.lardtom.propwash.race.GateStacking;
import de.lardtom.propwash.race.GhostKey;
import de.lardtom.propwash.race.GhostTrack;
import de.lardtom.propwash.race.LapTracker;
import de.lardtom.propwash.race.Leaderboard;
import de.lardtom.propwash.race.RaceFormat;
import de.lardtom.propwash.race.RacePayloads;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The race of whoever is spectated: lap, gate, split and times in a sidebar, and what Propwash tells the pilot (splits,
 * laps, missed gates) in the action bar, its countdown and finish as titles.
 *
 * <p>Only the pilot's own client times their race. It sends the server their laps, but not their gates unless it knows
 * someone watches through goggles, and then the pilot sees that too. So Propwash's own lap tracker follows every pilot
 * here as well, with the moves the server gets: also before anyone looks, so that the lap is right whenever someone
 * starts to. Lap times their client reported go before the tracker's. Only used with Propwash (Fpv).
 */
public final class Race {
    private static final long MILLI = 1_000_000L;
    /** The pilot's client takes the course whose start is nearest, up to this far. */
    private static final double COURSE_REACH = 64;
    private static final long SELECT_NANOS = 250 * MILLI;
    /** How long courses' gates are remembered: they can be edited. */
    private static final int COURSES_TICKS = 40;
    /** How long the tracker may take to notice the lap their client reported. */
    private static final int REPORT_TICKS = 10;
    private static final int SIDEBAR_TICKS = 2;
    private static final int BOARD_TICKS = 10;
    private static final int MESSAGE_TICKS = 50;

    private static final int GREEN = 0x55FF55;
    private static final int RED = 0xFF5555;
    private static final int ORANGE = 0xFFAA00;
    private static final int WHITE = 0xFFFFFF;
    private static final int GRAY = 0xBBBBBB;

    private static final Map<UUID, Run> RUNS = new HashMap<>();
    private static final Map<Integer, List<GateGeometry>> GATES = new HashMap<>();
    private static final Map<UUID, Viewer> VIEWERS = new HashMap<>();

    /** One pilot's. */
    private static final class Run {
        final LapTracker tracker = new LapTracker();
        ServerLevel level;
        String frame = "";
        long selected;
        /** Of this race; -1: none yet. */
        long last = -1;
        long best = -1;
        long total = -1;
        /** Laps as their client reported them, until the tracker has them too. */
        final Map<Integer, Long> reported = new HashMap<>();
        /** The lap they're in by their client's report; 0: nothing to check, -1: finished. */
        int lap;
        int checkAt;
        long lapStart;
        /** The leaderboard time and the gates the split reference is of. */
        GhostKey reference;
        List<GateGeometry> referenceGates;
        boolean unusable;
        long referenceLap = -1;
        Component personalBest;
        Component record;
        int boardAt;

        /** The last one, and how many there were. */
        Component message;
        int messages;
        Component title;
        int titles;
    }

    private static final class Viewer {
        UUID target;
        int messages;
        int titles;
        int busyUntil;
    }

    private Race() {
    }

    /** From RaceServerMixin: every move of a flown drone. */
    public static void moved(QuadcopterEntity drone, ServerPlayer pilot, Vec3 to, long now) {
        Run run = run(pilot);
        run.level = pilot.level();
        run.frame = drone.build().frame().key();
        Vec3 at = to.add(0, drone.getBbHeight() * 0.5, 0);
        if (now - run.selected >= SELECT_NANOS) {
            run.selected = now;
            select(run, at, now);
        }
        run.tracker.update(now, at.x, at.y, at.z);
        events(run);
    }

    /** Back to the home point: their client drops the race. */
    public static void reset(ServerPlayer pilot) {
        Run run = RUNS.get(pilot.getUUID());
        if (run != null) {
            run.lap = 0;
            run.tracker.abort(System.nanoTime(), LapTracker.AbortReason.RESET);
            run.tracker.resetPosition();
            events(run);
        }
    }

    /** A race start: the pilot's countdown begins when they hear of it, and what they do then is known here later. */
    public static void sent(ServerPlayer pilot, CustomPacketPayload payload) {
        if (!(payload instanceof RacePayloads.RaceStartS2C start)) {
            return;
        }
        Run run = run(pilot);
        long now = System.nanoTime();
        run.lap = 0;
        run.tracker.abort(now, LapTracker.AbortReason.RESTART);
        run.tracker.drainEvents();
        if (course(run, start.courseId(), now)) {
            run.tracker.beginCountdown(now, start.countdownNanos() + Math.clamp(pilot.connection.latency(), 0, 500) * MILLI);
            events(run);
        }
    }

    /** What their client says of their race, a moment before the move that did it. */
    public static void reported(ServerPlayer pilot, RacePayloads.RaceReportC2S report, long now) {
        Run run = run(pilot);
        run.checkAt = pilot.level().getServer().getTickCount() + REPORT_TICKS;
        run.lapStart = now;
        switch (report.kind()) {
            case START -> {
                run.lap = 1;
                run.reported.clear();
                if (run.tracker.courseId() != report.courseId()) {
                    course(run, report.courseId(), now);
                }
            }
            case LAP -> {
                run.lap = report.lap() + 1;
                run.reported.clear();
                run.reported.put(report.lap(), report.lapNanos());
            }
            case FINISH -> {
                run.lap = -1;
                run.total = report.totalNanos();
                run.tracker.setLapTarget(report.lap()); // theirs, if the course leaves it to them
            }
            case ABORT -> {
                run.lap = 0;
                run.tracker.abort(now, LapTracker.AbortReason.RESTART);
            }
        }
        events(run);
    }

    static void tick(MinecraftServer server) {
        int tick = server.getTickCount();
        if (tick % COURSES_TICKS == 0) {
            GATES.clear();
        }
        long now = System.nanoTime();
        RUNS.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        RUNS.forEach((id, run) -> {
            if (DronePiloting.pilotedBy(id).isEmpty()) {
                run.lap = 0;
                run.tracker.abort(now, LapTracker.AbortReason.SESSION_ENDED);
                run.tracker.resetPosition();
            }
            run.tracker.tick(now);
            events(run);
            if (run.lap != 0 && tick >= run.checkAt) {
                check(run);
                run.lap = 0;
            }
        });
    }

    /** If the tracker missed something the pilot's client didn't (lag): on from where they are. */
    private static void check(Run run) {
        LapTracker tracker = run.tracker;
        if (run.lap < 0) {
            if (tracker.racing()) {
                tracker.abort(System.nanoTime(), LapTracker.AbortReason.SESSION_ENDED);
                tracker.drainEvents();
                finish(run, run.total);
            }
            return;
        }
        if (tracker.lap() == run.lap || tracker.gates().isEmpty() || tracker.phase() == LapTracker.Phase.COUNTDOWN) {
            return;
        }
        long last = run.last;
        long best = run.best;
        tracker.abort(run.lapStart, LapTracker.AbortReason.RESTART);
        tracker.beginCountdown(run.lapStart, 0);
        LapTrackerAccessor access = (LapTrackerAccessor) (Object) tracker;
        access.spectate$lap(run.lap);
        access.spectate$nextGate(1 % tracker.gates().size());
        access.spectate$holeshot(false);
        tracker.drainEvents();
        begin(run);
        Long lap = run.reported.remove(run.lap - 1);
        if (lap != null) {
            run.last = last;
            run.best = best;
            long compared = tracker.hasReference() ? run.referenceLap : best;
            lap(run, run.lap - 1, lap, compared < 0 ? 0 : lap - compared, best >= 0 && lap < best);
        }
    }

    private static Run run(ServerPlayer pilot) {
        return RUNS.computeIfAbsent(pilot.getUUID(), id -> {
            Run run = new Run();
            run.tracker.setOpenings(gate -> legs(run, gate));
            return run;
        });
    }

    /** Between the legs of a gate counts as through it; Propwash only looks for them on the client. */
    private static boolean legs(Run run, int index) {
        List<GateGeometry> gates = run.tracker.gates();
        if (run.level == null || index < 0 || index >= gates.size() || !GateStacking.stackable(gates.get(index))) {
            return false;
        }
        Vec3 at = new Vec3(gates.get(index).x(), gates.get(index).y(), gates.get(index).z());
        List<GateEntity> found = run.level.getEntitiesOfClass(GateEntity.class, new AABB(at, at).inflate(0.25),
                gate -> !gate.isRemoved() && gate.courseId() == run.tracker.courseId() && gate.hasPass(index)
                        && gate.position().distanceTo(at) <= 0.25);
        return !found.isEmpty() && found.getFirst().base() == GateStacking.Base.LEGS;
    }

    private static CourseRegistry.Course course(int id) {
        CourseRegistry registry = CourseRegistry.get();
        return registry == null || id == 0 ? null : registry.course(id);
    }

    private static boolean here(Run run, CourseRegistry.Course course) {
        return course.dimension.equals(CourseRegistry.dimensionOf(run.level));
    }

    private static List<GateGeometry> gates(CourseRegistry.Course course) {
        return GATES.computeIfAbsent(course.id, id -> List.copyOf(course.toData().geometry()));
    }

    private static boolean course(Run run, int id, long now) {
        CourseRegistry.Course course = course(id);
        if (course == null || course.gates.isEmpty()) {
            return false;
        }
        if (run.tracker.courseId() != id) {
            begin(run);
            run.boardAt = 0;
        }
        run.tracker.setCourse(id, gates(course), course.pointToPoint(), now);
        run.tracker.setLapTarget(CourseLaps.set(course.laps) ? course.laps : 0);
        return true;
    }

    /** The course their client races them on: the nearest start, until they've started. */
    private static void select(Run run, Vec3 at, long now) {
        LapTracker tracker = run.tracker;
        if (tracker.racing() || tracker.phase() == LapTracker.Phase.COUNTDOWN) {
            CourseRegistry.Course course = course(tracker.courseId());
            if (course == null || course.gates.isEmpty() || !here(run, course)) {
                tracker.clearCourse(now);
            } else {
                tracker.setCourse(course.id, gates(course), course.pointToPoint(), now);
            }
            return;
        }
        CourseRegistry registry = CourseRegistry.get();
        CourseRegistry.Course nearest = null;
        double distance = COURSE_REACH * COURSE_REACH;
        for (CourseRegistry.Course course : registry == null ? List.<CourseRegistry.Course>of() : registry.courses()) {
            if (!course.gates.isEmpty() && here(run, course)) {
                GateGeometry start = gates(course).getFirst();
                double there = at.distanceToSqr(start.centerX(), start.centerY(), start.centerZ());
                // Courses can share a start: then still the one they were on.
                if (there < distance || there == distance && course.id == tracker.courseId()) {
                    distance = there;
                    nearest = course;
                }
            }
        }
        if (nearest != null) {
            course(run, nearest.id, now);
        } else if (tracker.phase() != LapTracker.Phase.FINISHED) {
            tracker.clearCourse(now);
        }
    }

    // ---- What the pilot is told, in Propwash's own words.

    private static void events(Run run) {
        for (LapTracker.Event event : run.tracker.drainEvents()) {
            int gate = event.gate() + 1;
            switch (event.type()) {
                case COUNTDOWN -> title(run, Component.literal(Long.toString(event.valueNanos())), ORANGE);
                case GO -> {
                    begin(run);
                    title(run, Component.translatable("propwash.race.msg.go"), GREEN);
                }
                case START -> {
                    begin(run);
                    CourseRegistry.Course course = course(run.tracker.courseId());
                    if (course != null) {
                        say(run, Component.translatable("propwash.race.msg.start", CourseRegistry.ref(course), CourseRegistry.formatLabel(course)), GREEN);
                    }
                }
                case GATE -> {
                    CourseElement kind = kind(run, event.gate());
                    List<Object> words = new ArrayList<>(List.of(gate, run.tracker.gates().size(), RaceFormat.time(event.valueNanos(), 2)));
                    if (!kind.gate()) {
                        words.addFirst(GateMounting.elementName(kind));
                    }
                    if (event.hasDelta()) {
                        words.add(RaceFormat.delta(event.deltaNanos(), 2));
                    }
                    say(run, Component.translatable("propwash.race.msg." + (kind.gate() ? "gate" : "element")
                            + (!event.hasDelta() ? "" : run.tracker.hasReference() ? "_ghost" : "_delta"), words.toArray()), color(event.deltaNanos()));
                }
                case LAP -> {
                    Long exact = run.reported.remove(event.lap());
                    long nanos = exact == null ? event.valueNanos() : exact;
                    long delta = event.hasDelta() ? event.deltaNanos() + nanos - event.valueNanos() : 0;
                    lap(run, event.lap(), nanos, delta, event.best() && event.hasDelta());
                }
                case FINISH -> finish(run, run.lap < 0 && run.total >= 0 ? run.total : event.valueNanos());
                case MISSED -> {
                    CourseElement kind = kind(run, event.gate());
                    say(run, kind.gate() ? Component.translatable("propwash.race.msg.missed", gate)
                            : Component.translatable("propwash.race.msg.missed_element", GateMounting.elementName(kind), gate), RED);
                }
                case WRONG_SIDE -> {
                    CourseElement kind = kind(run, event.gate());
                    say(run, Component.translatable("propwash.race.msg.wrong_side." + kind.key(), gate,
                            GateMounting.variantName(kind, run.tracker.gates().get(event.gate()).variant())), RED);
                }
                case WRONG_WAY -> say(run, Component.translatable("propwash.race.msg.wrong_way", gate), RED);
                case FALSE_START -> {
                    title(run, Component.translatable("propwash.race.msg.false_start"), RED);
                    say(run, Component.translatable("propwash.race.msg.false_start_penalty", RaceFormat.time(event.valueNanos(), 0)), RED);
                }
                case ABORT -> {
                    if (event.reason() != null && event.reason() != LapTracker.AbortReason.SESSION_ENDED) {
                        say(run, Component.translatable("propwash.race.msg.abort." + event.reason().name().toLowerCase(Locale.ROOT)), GRAY);
                    }
                }
            }
        }
    }

    private static void begin(Run run) {
        run.last = run.best = run.total = -1;
    }

    private static void lap(Run run, int lap, long nanos, long delta, boolean best) {
        run.last = nanos;
        run.best = run.best < 0 ? nanos : Math.min(run.best, nanos);
        MutableComponent text;
        if (run.tracker.pointToPoint()) {
            text = delta == 0 ? Component.translatable("propwash.race.p2p.msg.finish_time", RaceFormat.time(nanos, 2))
                    : Component.translatable("propwash.race.p2p.msg.finish_delta", RaceFormat.time(nanos, 2), RaceFormat.delta(delta, 2));
        } else {
            text = delta == 0 ? Component.translatable("propwash.race.msg.lap", lap, RaceFormat.time(nanos, 2))
                    : Component.translatable("propwash.race.msg.lap_delta", lap, RaceFormat.time(nanos, 2), RaceFormat.delta(delta, 2));
        }
        if (best) {
            text.append(" ").append(Component.translatable("propwash.race.msg.best").withColor(ORANGE));
        }
        say(run, text, color(delta));
    }

    private static void finish(Run run, long total) {
        run.total = total;
        title(run, Component.translatable("propwash.race.msg.finish_big"), ORANGE);
        if (!run.tracker.pointToPoint()) { // there the lap said it
            say(run, Component.translatable("propwash.race.msg.finish", RaceFormat.time(total, 2), RaceFormat.time(run.best, 2)), ORANGE);
        }
    }

    private static CourseElement kind(Run run, int gate) {
        List<GateGeometry> gates = run.tracker.gates();
        return gate >= 0 && gate < gates.size() ? gates.get(gate).kind() : CourseElement.GATE;
    }

    private static int color(long delta) {
        return delta < 0 ? GREEN : delta > 0 ? RED : WHITE;
    }

    private static void say(Run run, MutableComponent text, int color) {
        run.message = text.withColor(color);
        run.messages++;
    }

    private static void title(Run run, MutableComponent text, int color) {
        run.title = text.withColor(color);
        run.titles++;
    }

    // ---- To whoever looks on.

    /** Every tick of watching the target; whether something of their race is in the action bar. */
    static boolean show(ServerPlayer watcher, ServerPlayer target) {
        Run run = RUNS.get(target.getUUID());
        int tick = watcher.level().getServer().getTickCount();
        CourseRegistry.Course course = run == null || DronePiloting.pilotedBy(target.getUUID()).isEmpty() ? null : course(run.tracker.courseId());
        if (course == null) {
            hide(watcher);
            return false;
        }
        Viewer viewer = VIEWERS.computeIfAbsent(watcher.getUUID(), id -> new Viewer());
        if (!target.getUUID().equals(viewer.target)) {
            viewer.target = target.getUUID();
            viewer.messages = run.messages;
            viewer.titles = run.titles;
            viewer.busyUntil = 0;
        }
        if (tick >= run.boardAt) {
            run.boardAt = tick + BOARD_TICKS;
            board(run, course, target.getUUID());
        }
        if (viewer.messages != run.messages) {
            viewer.messages = run.messages;
            viewer.busyUntil = tick + MESSAGE_TICKS;
            watcher.sendOverlayMessage(run.message);
        }
        if (viewer.titles != run.titles) {
            viewer.titles = run.titles;
            watcher.connection.send(new ClientboundSetTitlesAnimationPacket(0, 20, 5));
            watcher.connection.send(new ClientboundSetTitleTextPacket(run.title));
        }
        if (tick % SIDEBAR_TICKS == 0) {
            Sidebar.show(watcher, CourseRegistry.label(course).copy().withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD), lines(run));
        }
        return tick < viewer.busyUntil;
    }

    static void hide(ServerPlayer watcher) {
        VIEWERS.remove(watcher.getUUID());
        Sidebar.hide(watcher);
    }

    private static List<Component> lines(Run run) {
        LapTracker tracker = run.tracker;
        long now = System.nanoTime();
        boolean laps = !tracker.pointToPoint();
        List<Component> lines = new ArrayList<>();
        if (tracker.racing()) {
            if (laps) {
                lines.add(line("Lap", tracker.lap() + (tracker.lapTarget() > 0 ? "/" + tracker.lapTarget() : ""), WHITE));
            }
            lines.add(line("Time", RaceFormat.time(tracker.currentLapNanos(now), 1), WHITE));
            lines.add(line("Next gate", tracker.nextGate() + 1 + "/" + tracker.gateCount(), WHITE));
            long split = tracker.splitDeltaNanos();
            lines.add(line("Split", split == 0 ? "-" : RaceFormat.delta(split, 2), color(split)));
        } else if (tracker.phase() == LapTracker.Phase.COUNTDOWN) {
            lines.add(line("Starts in", RaceFormat.time(tracker.countdownRemainingNanos(now), 1), ORANGE));
        } else if (run.total >= 0) {
            lines.add(line("Finished", RaceFormat.time(run.total, 2), ORANGE));
        } else {
            lines.add(Component.literal("Not racing").withStyle(ChatFormatting.GRAY));
        }
        if (laps && run.last >= 0) {
            lines.add(line("Last lap", RaceFormat.time(run.last, 2), WHITE));
            lines.add(line("Best lap", RaceFormat.time(run.best, 2), WHITE));
        }
        if (run.personalBest != null) {
            lines.add(run.personalBest);
        }
        if (run.record != null) {
            lines.add(run.record);
        }
        return lines;
    }

    private static MutableComponent line(String name, String value, int color) {
        return Component.literal(name + ": ").withStyle(ChatFormatting.GRAY).append(Component.literal(value).withColor(color));
    }

    /** Their best and the record from the leaderboard, and the splits of their best: what Propwash compares them with. */
    private static void board(Run run, CourseRegistry.Course course, UUID pilot) {
        CourseRegistry registry = CourseRegistry.get();
        Leaderboard board = registry.board(course);
        Leaderboard.Entry best = board.best(pilot, Leaderboard.clipFrame(run.frame));
        run.personalBest = best == null ? null : line("Their best", RaceFormat.time(best.nanos(), 2), WHITE);
        run.record = board.record(null).map(entry -> line("Record", RaceFormat.time(entry.nanos(), 2), WHITE)
                .append(Component.literal(" " + entry.name()).withStyle(ChatFormatting.GRAY))).orElse(null);
        List<GateGeometry> gates = run.tracker.gates();
        GhostKey key = best == null ? null : GhostKey.of(best);
        boolean read = key != null && key.equals(run.reference) && gates.equals(run.referenceGates)
                && (run.unusable || run.tracker.hasReference()); // gone from the tracker after another course
        if (key == null || read || !registry.entryGhosts().has(course.key(), key)) {
            return;
        }
        run.reference = key;
        run.referenceGates = gates;
        long[] splits = new long[0];
        EntryGhost ghost = registry.entryGhosts().get(course.key(), key);
        if (ghost != null) {
            try {
                splits = ghost.decodeTrack().splits(gates, run.tracker.openings());
            } catch (IOException e) {
                // Broken: compared with the laps of this session, like on their client.
            }
        }
        run.unusable = !GhostTrack.completeSplits(splits);
        run.referenceLap = run.unusable ? -1 : splits[0];
        run.tracker.setReference(run.unusable ? new long[0] : splits);
    }
}
