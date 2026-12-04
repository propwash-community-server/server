# Not loaded yet: try again in a second.
$execute in $(dim) unless loaded $(x) 0 $(z) run return run schedule function snowfall:overcast/apply 20t
$execute in $(dim) unless loaded $(x2) 0 $(z2) run return run schedule function snowfall:overcast/apply 20t
$execute in $(dim) run fillbiome $(x) -64 $(z) $(x2) 319 $(z2) snowfall:overcast replace minecraft:plains
$execute in $(dim) run fillbiome $(x) -64 $(z) $(x2) 319 $(z2) snowfall:overcast_snowy replace minecraft:snowy_plains
$execute in $(dim) run forceload remove $(x) $(z) $(x2) $(z2)
function snowfall:overcast/next
