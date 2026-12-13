# Every tick until the chunk is there (30 s at most).
scoreboard players add @s random_rtp.wait 1
execute store result storage random:rtp x int 1 run scoreboard players get @s random_rtp.x
execute store result storage random:rtp z int 1 run scoreboard players get @s random_rtp.z
execute if score @s random_rtp.wait matches 600.. run return run function random:rtp/fail
function random:rtp/try with storage random:rtp
