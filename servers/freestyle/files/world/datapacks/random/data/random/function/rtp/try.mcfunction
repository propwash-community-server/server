# spreadplayers: the highest block, unless that's liquid or fire. Then another spot.
$execute in worlds:random unless loaded $(x) 0 $(z) run return 0
$execute store success score @s maps_rtp_ok in worlds:random run spreadplayers $(x) $(z) 0 1 false @s
function random:rtp/unforce with storage random:rtp
execute if score @s maps_rtp_ok matches 1 run return run scoreboard players set @s random_rtp.wait 0
execute if score @s random_rtp.tries matches 15.. run return run function random:rtp/fail
function random:rtp/pick
