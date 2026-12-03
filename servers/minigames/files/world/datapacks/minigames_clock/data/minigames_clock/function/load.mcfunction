# The lobby and the game maps always at noon (the game rules are in server.toml's [gamerules]).
time of maps:lobby set noon
time of maps:lobby pause
# Hide and Seek: Mosslorn, with its border.
time of maps:mosslorn set noon
time of maps:mosslorn pause
execute in maps:mosslorn run worldborder center -75 60
execute in maps:mosslorn run worldborder set 1880
time of maps:battle_royale set noon
time of maps:battle_royale pause
weather clear
