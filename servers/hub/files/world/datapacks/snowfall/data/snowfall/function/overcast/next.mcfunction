scoreboard players add #fx snowfall 64
execute if score #fx snowfall >= #fto snowfall run scoreboard players add #fz snowfall 64
execute if score #fx snowfall >= #fto snowfall store result score #fx snowfall run data get storage snowfall:fill from
execute if score #fz snowfall >= #fto snowfall run return run function snowfall:overcast/done
schedule function snowfall:overcast/step 1t
