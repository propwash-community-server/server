scoreboard players set #t snowfall 0
execute if score #on snowfall matches 1 as @e[type=minecraft:marker,tag=snowfall.center] at @s run function snowfall:try
