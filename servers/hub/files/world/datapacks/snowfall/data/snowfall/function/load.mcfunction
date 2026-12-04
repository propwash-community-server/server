# Settings (kept across reloads; change with /scoreboard players set #<name> snowfall <value>):
#   #on      1 = snow builds up, 0 = paused (flakes keep falling)
#   #every   ticks between build-up attempts (20 = one per second; 140 = ~3 layers on avg over 24 days if always loaded)
#   #max     highest snow layer count it builds to (1-8)
#   #pevery  ticks between snowflake bursts per player
#   #flakes  1 = snowflakes on, 0 = off
#   #gustchance  per-mille chance per calm burst that a heavier gust starts (5 = about one gust every ~2 min)
#   #overcast  1 = rain weather on every start (grey sky; nothing falls where the biome is snowfall:overcast,
#            see overcast/start), 0 = leave the weather alone. The hub has advance_weather off, so it stays.
scoreboard objectives add snowfall dummy
execute unless score #on snowfall matches 0.. run scoreboard players set #on snowfall 1
execute unless score #every snowfall matches 1.. run scoreboard players set #every snowfall 140
execute unless score #max snowfall matches 1.. run scoreboard players set #max snowfall 3
execute unless score #pevery snowfall matches 1.. run scoreboard players set #pevery snowfall 10
execute unless score #flakes snowfall matches 0.. run scoreboard players set #flakes snowfall 1
execute unless score #gustchance snowfall matches 0.. run scoreboard players set #gustchance snowfall 5
execute unless score #overcast snowfall matches 0.. run scoreboard players set #overcast snowfall 1
execute if score #overcast snowfall matches 1 run weather rain
