# The middle of a random chunk inside the border (4000: chunks -123..122), not in the 400x400 spawn square
# (|x|, |z| up to 200 + 16): random.border and random.spawn-size in config/worlds.properties. New terrain is
# made in the background (forceload): spreadplayers alone would freeze the server while it generates.
execute store result score @s random_rtp.x run random value -123..122
execute store result score @s random_rtp.z run random value -123..122
scoreboard players operation @s random_rtp.x *= #16 random_rtp.x
scoreboard players operation @s random_rtp.z *= #16 random_rtp.x
scoreboard players add @s random_rtp.x 8
scoreboard players add @s random_rtp.z 8
execute if score @s random_rtp.x matches -216..216 if score @s random_rtp.z matches -216..216 run return run function random:rtp/pick
scoreboard players add @s random_rtp.tries 1
scoreboard players set @s random_rtp.wait 1
scoreboard players set @s maps_rtp_ok 0
execute store result storage random:rtp x int 1 run scoreboard players get @s random_rtp.x
execute store result storage random:rtp z int 1 run scoreboard players get @s random_rtp.z
function random:rtp/force with storage random:rtp
