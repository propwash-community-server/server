scoreboard players add #t snowfall 1
scoreboard players add #pt snowfall 1
execute if score #pt snowfall >= #pevery snowfall run function snowfall:flakes
execute if score #t snowfall >= #every snowfall run function snowfall:accumulate
