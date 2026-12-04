scoreboard players set #pt snowfall 0
# Random gusts: when calm, a 1 in #gustchance chance per burst to start a gust of 20-60 s (40-120 bursts at #pevery 10).
execute if score #gust snowfall matches 1.. run scoreboard players remove #gust snowfall 1
execute unless score #gust snowfall matches 1.. store result score #r snowfall run random value 1..1000
execute unless score #gust snowfall matches 1.. if score #r snowfall <= #gustchance snowfall store result score #gust snowfall run random value 40..120
# A few flakes above each nearby player, starting above the highest block (so not indoors), only shown to that player.
execute if score #flakes snowfall matches 1 as @e[type=minecraft:marker,tag=snowfall.center] at @s as @a[distance=..160] at @s positioned over motion_blocking_no_leaves run particle minecraft:snowflake ~ ~6 ~ 10 2 10 0 8 normal @s
# During a gust: extra flakes, a bit wider and drifting sideways.
execute if score #flakes snowfall matches 1 if score #gust snowfall matches 1.. as @e[type=minecraft:marker,tag=snowfall.center] at @s as @a[distance=..160] at @s positioned over motion_blocking_no_leaves run particle minecraft:snowflake ~ ~7 ~ 12 3 12 0.03 14 normal @s
