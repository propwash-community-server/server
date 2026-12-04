# One-time: turns a map's plains into snowfall:overcast and its snowy plains into snowfall:overcast_snowy
# (the same biomes, but nothing falls in rain), so the rain weather (#overcast) only greys the sky. Only
# the biome changes, no blocks: grass, leaves and water look the same, and water only freezes where it
# already did (the snowy plains around the map). Run as:
#   /function snowfall:overcast/start {dim:"maps:spawn",from:-400,to:400}
# It goes through the square from..to in x and z, 64x64 columns (all heights) at a time, about one
# every 2 seconds, force-loading each for a moment. #fill snowfall is 1 while it runs, 0 when done.
$data modify storage snowfall:fill dim set value "$(dim)"
$data modify storage snowfall:fill from set value $(from)
$scoreboard players set #fx snowfall $(from)
$scoreboard players set #fz snowfall $(from)
$scoreboard players set #fto snowfall $(to)
scoreboard players set #fill snowfall 1
# A 64x64 column is 1.6 million blocks, over the 32768 default: raised while it runs, then put back.
execute store result storage snowfall:fill mbm int 1 run gamerule max_block_modifications
gamerule max_block_modifications 2000000
function snowfall:overcast/step
