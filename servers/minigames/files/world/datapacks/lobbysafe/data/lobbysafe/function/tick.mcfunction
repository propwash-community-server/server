# As the hub's hubsafe, but only in the lobby: Resistance V (amplifier 4) blocks all damage except the void
# (lobby_void takes care of that) and /kill; no particles, given again if it's lost. Taken away outside
# the lobby, so the games can hurt players.
execute as @a[predicate=!lobbysafe:has_resistance] at @s if dimension maps:lobby run effect give @s minecraft:resistance infinite 4 true
execute as @a[predicate=lobbysafe:has_resistance] at @s unless dimension maps:lobby run effect clear @s minecraft:resistance
