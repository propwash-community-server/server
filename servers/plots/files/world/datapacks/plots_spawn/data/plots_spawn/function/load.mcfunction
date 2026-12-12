# Runs on every server start, so this holds even after a world reset.

# New players and respawns land in the plot world (FabricPlots' own /plot world spot), not the overworld.
# Christmas 2026: the Christmas Village spawn (pedestal at -9 10); before and after it was 40 75 39.
execute in fabricplots:plots run setworldspawn -9 68 10

# Propwash also saves assisted laps (its save_assisted_laps rule), on every server start.
gamerule propwash:save_assisted_laps true
