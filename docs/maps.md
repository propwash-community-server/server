# Maps

Maps live on two servers: `freestyle` (open maps to fly around) and `race` (race tracks), each
with its own copy of the `lobby` as spawn; `equilibrium` is on both. On a server, each map is a
dimension `maps:<name>`, listed in `servers/<server>/maps/<name>.toml`
([freestyle](../servers/freestyle/maps/), [race](../servers/race/maps/)) with its title, author and
world border. The map is what's in the server's world: builders edit it there, and it's backed up
with the rest of the server; a map on both servers is two separate copies.
The bucket is where maps are handed in: `<server>/maps/<name>.tar.gz` is put on a server only when
it doesn't have the map yet (a new map, or a new server), or when someone applies it. Only the
overworld terrain is kept; old maps are upgraded as they are explored, so the first visit can be
slow.

## Adding a map

1. Upload the save folder (the one with `level.dat`):

   ```
   uv run upload "<save folder>" flowmap --server race --local
   ```

   `--local` uploads to the local store; drop it for the real bucket. Upload to the real bucket
   before the PR below is merged: a deploy that can't find the map's archive fails.
2. Open a PR with `servers/<server>/maps/<name>.toml`, the title and author shown to players entering
   the map, and its world border (center and size in blocks, a square around the built part):

   ```toml
   title = "Flowmap"
   author = "SHO"
   border = { x = 24, z = 32, size = 224 }
   ```

   Chunks the save doesn't have are void, also inside the border. `generator = { biome = "minecraft:deep_ocean",
   layers = [["bedrock", 1], ["water", 20]] }` fills them with flat layers instead, from y -64 up (Tideworn's sea).
   The border is set on every start, so changing it
   takes effect on the next deploy. `rank = "Beginner"` (or `"Intermediate"`, `"Advanced"`, `"Pro"`)
   ranks the map: `/race` groups its race courses under it ([Race courses](servers.md#race-courses)). A map made by more than one person lists its roles, one line each:
   `credits = ["Uncrashed map by SHO", "Adapted by pincil"]` shows the lines under the title when a player
   enters the map (names in Propwash yellow), and under the map in `/map` and its courses in `/race` (instead of
   "by <author>"). A title has only one subtitle line: the second and third are drawn with the maps resource pack's
   `propwash:credits1`/`credits2` fonts (vanilla's glyphs, lower down) and centred with its `propwash:space` font,
   using `deploy/files/font_widths.json` (both made by `deploy/files/make_credit_fonts.py`). Players without the
   pack see boxes there. Credits with other than plain ASCII characters, or more than three lines, fall back to the
   first line under the title and the rest above the hotbar. `rtp = false` keeps the map out of `/rtp` (`/map rtp`, a
   random spot on a random map) and `/rtp <map>` (a random spot on it); the lobby has it. `/rtp <map>` lands on
   the highest block of a random column inside `rtp_area = { x = [from, to], z = [from, to] }`
   (else anywhere inside the border), not on liquids, fire or void; `rtp_y = { min = ..., max = ... }`
   keeps it between those heights (`max`: the highest block below it, for maps with roofs). After
   10 tries without a spot it's the map's spawn. Each player waits `rtp_cooldown` seconds
   (the server's `server.toml`, 15) between two `/rtp`, staff too. A mannequin tagged `propwash.map.rtp` runs
   `/map rtp`, like the map signposts (see [Lobby](#lobby)). All this is freestyle's; on race, `/rtp` is a
   random race instead (see [servers.md](servers.md)), and `rtp`, `rtp_area` and `rtp_y` do nothing there.
   `hidden = true` makes it a secret map (race's Flowmap): its courses aren't in `/race`, `/map`, `/rtp` or
   their tab completion, so only `/race <course>` (or `/map <name>` on freestyle) gets there; a new lap or class
   record on it is told only to the pilot who set it, and none of its times, results or leaderboards go to
   the Discord bot (`mods/tweaks`, SecretMaps).

   Once it's merged and deployed, the server restarts with the new dimension, its clock, its race courses
   and a `/map <name>` entry.
3. In game, a builder goes to the map and sets its spawn (until then, `/map <name>` does nothing):

   ```
   /execute in maps:flowmap run tp @s <x> <y> <z>
   /warp set flowmap
   ```

   On the local stack, maps are blank platforms, and a new stack comes with their warps already set.

## Map signposts

Right-clicking an entity tagged `propwash.map.<name>` (an armor stand, a mannequin...) on freestyle, race or plots
runs `/map <name>` for that player (`mods/tweaks`; before Flan, which otherwise refuses touching armor
stands, and only for tagged entities). Staff place one, for example:

```
/summon minecraft:armor_stand ~ ~ ~ {Invulnerable:1b,NoGravity:1b,Tags:["propwash.map.flowmap"],CustomName:"Flowmap",CustomNameVisible:1b}
```

or tag an existing one: `/tag @e[type=armor_stand,limit=1,sort=nearest] add propwash.map.flowmap`.

## Lobby

Players new to freestyle or race start at its world spawn, on the `lobby` map (by Rave_X10); returning players come
back where they left, and `/spawn` takes anyone there. In the lobby, mannequins tagged
`propwash.map.<map>` are signposts to the maps (see Map signposts above); they're part of the map, so
they came with its upload. Staff set the spawn once, standing on the spot:

```
/warp set lobby
/execute in maps:lobby run setworldspawn ~ ~ ~
/spawn set
```

`/spawn set` (Essential Commands) is checked against op, not LuckPerms: briefly `/op` yourself for it.

Falling into the void under the lobby (below y -70) takes players back to the spawn
(`files/world/datapacks/lobby_void`): a marker entity tagged `propwash.lobby_spawn`, placed once at
the spawn spot and saved with the map:

```
/summon minecraft:marker ~ ~ ~ {Tags:["propwash.lobby_spawn"]}
```

## Breaking glass

On the maps, fast drones smash glass and glass panes (Propwash's `propwash:drones_break_blocks` game
rule, in freestyle's and race's `[gamerules]`; the blocks are its tag `propwash:drone_breakable`, a 5" breaks a pane
from about 42 km/h), and [`mods/regen`](../mods/regen/) puts them back. Flan protects the maps, so
regen lets those drone breaks through, for drones only: players can't break glass by hand. Blocks
that hold data (decorated pots) don't break.

Broken blocks come back after 3 minutes, one by one with their sound, only into an empty spot and
not into a player or drone; before the server stops, all of them come back, and the list is saved in
`world/data/regen.dat` in case of a crash. In `[config."config/regen.properties"]` in
each map server's `server.toml` (read again when it changes, no restart):

| Setting | Does |
|---|---|
| `seconds` | seconds until a broken block comes back, on every map |
| `seconds.<map>` | that map's own time, or `off` for no breaking there |

On plots it's per plot: only where the owner turned on the `drone-glass` flag (`/plot flag set
drone-glass on`, or /plot menu, Visitor permissions), and then anyone's drone breaks glass there,
the owner's too; or `drone-glass-members`, and then only the owner's and trusted players' drones do (whatever
`drone-glass` says). It comes back after the plot's `/plot glassregen <seconds>` (10 to 1800, default 180),
and only into the same plot with the same owner (not into a plot cleared or given away meanwhile).
Roads and plots without the flag stay intact.

The server log has a line for every drone break Propwash refused, with the reason
(`Drone break refused for ...: PROTECTED`, `TOO_WEAK`, `COURSE`...).

## Drift Arena and Moto Arena

Two maps by LardTom with animated vehicles for drones to chase, each run by its own datapack:

| Map | Vehicles | Datapack | Operators |
|---|---|---|---|
| `driftpark`, "Drift Arena" | two drift cars, placeable furniture | `driftpark-datapack.zip` (hub, freestyle, race, plots, so furniture works anywhere) | `/function drift:help` |
| `motoarena`, "Moto Arena" | bikes and a buggy | `arena-datapack.zip` (freestyle) | `/function arena:help` |

The datapacks are in `files/world/datapacks/` of those servers. Their models and sounds are in one
resource pack for both, in the world store (`fpv/resourcepacks/propwash-maps-<sha1>.zip`), as the
hub's, freestyle's, race's, plots' and minigames' `resource-pack`, offered on joining (not required). Without it the vehicles
and furniture are invisible. Rotating and picking up Drift Arena furniture takes a stick named
`Drift Tool` (Flan's inspection tool on freestyle and race is a wooden hoe, so they don't clash).

Never run `/function drift:build` or `/function arena:build` on a server: besides rebuilding the map,
they move the world spawn and change game rules (`arena:build` also turns on a respawn teleport).

To update: put the new datapack zip in place, upload the new resource pack under a new name and change
the URL and SHA-1 in the five `server.toml` files (hub, freestyle, race, plots, minigames), deploy, then run `/function drift:reset` or
`/function arena:reset` once on the map (it respawns the vehicles). A map itself only changes with
`uv run upload` and `uv run apply freestyle <name>`.

### Drone nets

Drone nets are vanilla copper blocks that the maps pack (`propwash-maps-a72ac5fa.zip`, from 2026-11-17)
renames (English only) and draws as a thin, slightly sagging rope net (32x32 textures). They were picked
among copper blocks the maps didn't use, so no map changes look:

| In creative | Block | Looks |
|---|---|---|
| Drone Net | `oxidized_copper_bars` | the net, upright like bars |
| Worn Drone Net | `copper_bars` | greyer rope, a few broken strands |
| Torn Drone Net | `waxed_copper_bars` | a ragged hole with strands hanging into it |
| Flat Drone Net | `copper_trapdoor` | one flat net in the middle of the trapdoor (floor or ceiling) |
| Worn Flat Drone Net | `exposed_copper_trapdoor` | flat, worn |
| Torn Flat Drone Net | `weathered_copper_trapdoor` | flat, torn |

There are no waxed nets to pick: nets can't age, be scraped or waxed anyway (below). Older maps used
waxed oxidized copper bars as nets; those still look like nets where they are placed, but in the
inventory they have their vanilla name and icon again.

It is mostly looks: the blocks, hitboxes and ids stay vanilla, so no datapack is needed, and players
without the pack see ordinary copper bars and trapdoors. In creative, search "drone net".
[`mods/tweaks`](../mods/tweaks/) (`DroneNets`) keeps nets as they are on every server: they don't age,
axes don't scrape them, honeycomb doesn't wax them, and flat nets never open (hand, redstone, wind
charges). Clicking a flat net can show it opening for a moment on that player's screen; the server
puts it back at once. Placing and breaking a net play the pack's own sounds for everyone nearby
(`propwash:block.drone_net.place`, a soft thump and rustle, and `propwash:block.drone_net.break`, a
twangier thump with a rope creak; three variants each, synthesized by
[`deploy/files/drone_nets/netsound.py`](../deploy/files/drone_nets/netsound.py)).
The whole pack is built with
[`deploy/files/drone_nets/buildpack.py`](../deploy/files/drone_nets/buildpack.py).

In WorldEdit (hub, freestyle, race, plots) `drone_net`, `drone_net_worn`, `drone_net_torn`,
`drone_net_flat`, `drone_net_flat_worn` and `drone_net_flat_torn` work as block names, with
states, in patterns and masks ([`mods/blockaliases`](../mods/blockaliases/)), e.g. `//set drone_net`.

### Run coins

The minigames endless runs' coins are drawn by the maps pack (`propwash-maps-a7bba694.zip`, from
2026-12-08) as a coloured coin with "+10", "+25", "+50", "+100" or "+300" on it: gold nuggets, gold
ingots, emeralds, diamonds and nether stars with `custom_model_data` `coin_<N>`; the +0.1x power-up is
an experience bottle with `coin_boost`, drawn as a green "x" coin. Every other one of
those items keeps its vanilla look, and players without the pack see the vanilla items. The coins are
added to the pack by `pack/coins.py` in the minigames repo; the pack's sources are in the
propwash-server-pack repo.

## Halloween

For Halloween 2026 (package `propwash-halloween-server-2026-10-18`) hub, fpv and plots offer
`fpv/resourcepacks/propwash-maps-halloween-855e1980.zip` instead of the regular maps pack: the same
Drift Arena and Moto Arena assets plus Halloween drones (the 5" freestyle frame becomes a witch's
broom, a jack-o'-lantern whoop, a ghost cinewhoop and more), orange and purple parts, and spooky
sounds. It only replaces assets, never the mod or the flight physics.

`halloween-lobby-datapack.zip` (in `files/world/datapacks/` of all three) adds a biome,
`propwash_halloween:lobby`, with Halloween music, a purple sky, orange fog and autumn colours. It
does nothing until painted over an area, after the restart that loads it (new biomes need a restart,
`/reload` isn't enough), standing there so the chunks are loaded:

```
/gamerule max_block_modifications 1000000
/execute in <dimension> run fillbiome <x1> <y1> <z1> <x2> <y2> <z2> propwash_halloween:lobby
/gamerule max_block_modifications 32768
```

After Halloween, in this order:

1. Paint the old biome back over every area painted, with the same `fillbiome` (for example
   `minecraft:plains`). A chunk left on the Halloween biome breaks once the datapack is gone.
   2026-11-01: no chunk on hub, fpv or plots had it (it was never painted), so nothing to do.
2. Remove `halloween-lobby-datapack.zip` from the three servers' `files/world/datapacks/`. Done 2026-11-01.
3. In the three `server.toml` files, swap `resource-pack` and `resource-pack-sha1` back to the
   regular pack. Done 2026-11-01: `propwash-maps-4420b613.zip`, the regular pack plus the backpack model.
4. Deploy, then delete `world/datapacks/halloween-lobby-datapack.zip` on each server (deploys copy
   `files/` but never delete) and restart them.

## Christmas snow

From December 2026 the hub spawn (`maps:spawn`, a snowy copy of the lobby built on dev) has the `snowfall`
datapack (`servers/hub/files/world/datapacks/snowfall/`): snowflakes above each player within 160 blocks of a
marker tagged `snowfall.center` (it came with the map, at the spawn), random gusts, and snow that builds up
very slowly on a random column within 160 blocks of the marker, only while those chunks are loaded.

The sky is grey: the datapack sets rain on every start (`#overcast`; the hub has `advance_weather` off, so it
stays), and the spawn's biomes are its own `snowfall:overcast` and `snowfall:overcast_snowy`: plains and snowy
plains as they are (grass, leaves and water look the same; water only freezes in the snowy plains around the
map, as before), but nothing falls in rain there. Weather is the same in every hub world, so it rains for real
in `maps:creative` and `maps:mountains`. The biomes were painted once (2026-12, inside the 800-block border),
after the restart that loaded them:

```
/function snowfall:overcast/start {dim:"maps:spawn",from:-400,to:400}
```

It takes about 3 minutes (`#fill snowfall` is 0 when done) and changes no blocks. Chunks generated later
(outside what's there now) come as plain `minecraft:plains`: run it again over them.

Settings are scores on the `snowfall` objective, kept across restarts: `#on` (1/0, build-up), `#every` (ticks
between build-up tries, 140), `#max` (layers, 3), `#pevery` (ticks between flake bursts, 10), `#flakes` (1/0),
`#gustchance` (per mille, 5), `#overcast` (1/0, rain on start); for example
`/scoreboard players set #every snowfall 70`.

After Christmas, in this order:

1. `#on 0` stops the build-up (the snow stays), `#flakes 0` the flakes, `#overcast 0` and `/weather clear`
   the grey sky.
2. Paint the old biomes back while the datapack is still there: a chunk left on `snowfall:overcast*` breaks
   once it's gone (as with the Halloween biome above). Standing in `maps:spawn`:
   ```
   /gamerule max_block_modifications 2000000
   /forceload add -400 -400 399 399
   /execute in maps:spawn run fillbiome -400 -64 -400 399 319 399 minecraft:plains replace snowfall:overcast
   /execute in maps:spawn run fillbiome -400 -64 -400 399 319 399 minecraft:snowy_plains replace snowfall:overcast_snowy
   /forceload remove -400 -400 399 399
   /gamerule max_block_modifications 32768
   ```
   (or in 64-block squares if the whole square at once is too much for the hub's memory).
3. Remove the datapack from the repo, deploy, delete `world/datapacks/snowfall` on the hub (deploys never
   delete) and restart it; kill the marker.

## In game

Spawns and spots are [Essential Commands](https://modrinth.com/mod/essential-commands) warps stored
in each map server's world: `<map>` is the map's spawn, `<map>_<spot>` a spot on it (e.g. `mosslorn_waterfall`).
Each map also has its own clock, paused at noon by default.

| Task | Command |
|---|---|
| List maps / go to one | `/map`, `/map <map>` |
| List warps / go to one | `/warp list`, `/warp tp <name>` |
| Add a warp (builders) | `/warp set <name>`; to move one, `/warp delete` it first |
| Set the map's time (builders) | `/time set <noon\|night\|ticks>`, `/time pause`, `/time resume` |

[Propwash](https://www.curseforge.com/minecraft/mc-mods/propwash-fpv) race courses in the save are
added when the map is put on the server (seeded or applied). Only the course owner from the save
can edit them.

## Updating and removing

Deploys never touch a map the server already has. To replace one with a new save, upload it again
under the same name and apply it (`--local` for the local stack; the server restarts):

```
uv run upload "<save folder>" flowmap --server race
uv run apply race flowmap
```

In-game changes to the map are lost and its race courses (with lap times) are replaced; its warps
stay.

To remove a map, delete its `.toml` file. Servers that already have it keep it until you delete
`world/dimensions/maps/<name>` and its files in `world/datapacks/maps/data/maps/`. Its race courses
stay until `/propwash race delete`.

Locally, a map missing from the local store is a 5x5 stone platform at y 99 (a flat map is just
its superflat ground). These are added when the stack starts, so run `docker compose -f local/compose.yaml up -d` again after adding a map.
