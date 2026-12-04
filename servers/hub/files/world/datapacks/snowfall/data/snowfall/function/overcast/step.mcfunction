execute store result storage snowfall:fill x int 1 run scoreboard players get #fx snowfall
execute store result storage snowfall:fill z int 1 run scoreboard players get #fz snowfall
execute store result storage snowfall:fill x2 int 1 run scoreboard players add #fx snowfall 63
execute store result storage snowfall:fill z2 int 1 run scoreboard players add #fz snowfall 63
scoreboard players remove #fx snowfall 63
scoreboard players remove #fz snowfall 63
function snowfall:overcast/forceload with storage snowfall:fill
schedule function snowfall:overcast/apply 20t
