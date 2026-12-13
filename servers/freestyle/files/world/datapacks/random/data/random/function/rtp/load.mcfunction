# The cooldown is freestyle's (maps:rtp/cooldown, the same maps_rtp_* scores): one /rtp cooldown everywhere.
scoreboard objectives add random_rtp.x dummy
scoreboard objectives add random_rtp.z dummy
scoreboard objectives add random_rtp.wait dummy
scoreboard objectives add random_rtp.tries dummy
scoreboard players set #16 random_rtp.x 16
