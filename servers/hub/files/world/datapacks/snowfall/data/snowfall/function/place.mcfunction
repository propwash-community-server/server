# Runs in the air block above the highest non-air block of the column.
execute if block ~ ~-1 ~ minecraft:snow run return run function snowfall:grow
execute unless block ~ ~ ~ minecraft:air run return 0
execute if block ~ ~-1 ~ #snowfall:no_snow run return 0
execute if block ~ ~-1 ~ #minecraft:slabs[type=bottom] run return 0
execute if block ~ ~-1 ~ #minecraft:stairs[half=bottom] run return 0
setblock ~ ~ ~ minecraft:snow[layers=1]
