function random:rtp/unforce with storage random:rtp
scoreboard players set @s random_rtp.wait 0
tellraw @s {"text": "No good spot found, try /rtp again.", "color": "gray"}
