package community.propwash.spectate.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

/** To put a tracker in the lap the pilot's own one is in (Race). */
@Pseudo
@Mixin(targets = "de.lardtom.propwash.race.LapTracker", remap = false)
public interface LapTrackerAccessor {
    @Accessor("lap")
    void spectate$lap(int lap);

    @Accessor("nextGate")
    void spectate$nextGate(int gate);

    @Accessor("holeshotPending")
    void spectate$holeshot(boolean pending);
}
