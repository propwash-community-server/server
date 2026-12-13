# As the player, in worlds:random: /random rtp, and /rtp there (deploy.py). Once at a time.
execute if score @s random_rtp.wait matches 1.. run return 0
function maps:rtp/cooldown
execute unless score @s maps_rtp_go matches 1 run return 0
scoreboard players set @s random_rtp.tries 0
tellraw @s {"text": "Looking for a spot...", "color": "gray"}
function random:rtp/pick
