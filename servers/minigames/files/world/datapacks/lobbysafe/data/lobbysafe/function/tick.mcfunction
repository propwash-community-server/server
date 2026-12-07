# The minigames mod keeps players safe now (no damage in the lobby, no fall or void damage in a round).
# This pack's earlier version gave everyone in the lobby an infinite Resistance V and took it away in the
# games; without that, players would keep it forever. So it takes it away from whoever still has it, for
# as long as players who were here before it changed may come back. Then it can go (and be deleted on prod
# by hand: the deploy never deletes files).
effect clear @a[predicate=lobbysafe:has_resistance] minecraft:resistance
