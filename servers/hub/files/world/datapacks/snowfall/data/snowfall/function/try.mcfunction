# One random column within 160 blocks of the marker.
execute store result storage snowfall:tmp x int 1 run random value -160..159
execute store result storage snowfall:tmp z int 1 run random value -160..159
function snowfall:try_at with storage snowfall:tmp
