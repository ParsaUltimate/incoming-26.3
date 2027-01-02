# Testing Incoming on Fabric 26.3

[Русский](ru/fabric.md)

All six weapon selections have experimental launch paths. The original guide describes the full NeoForge edition. Never open an existing world with this build. Missing blocks, entities or data can be lost on save.

1. Make a separate Minecraft Java Edition 26.3 instance with Java 25 and Fabric Loader 0.20.1.
2. Add Fabric API 0.170.0+26.3 and the development JAR built from this branch to its empty `mods` folder. Leave out the NeoForge JAR and optional integrations. Use the same build on both sides for server experiments.
3. Start a new creative world. Look for the Incoming tab. To check the recipe in survival, place redstone above a spyglass, a compass below it and an iron ingot on each side.
4. Hold the Strike Designator in first person. Hold right-click for the scope and use the wheel to cycle weapons. The rangefinder uses loaded blocks and entities. It cannot locate distant terrain or moving contraptions outside that view.
5. Sneak and right-click to edit weapon, count and spread. Choose **Done** to send settings to the server. **Cancel** or Escape discards edits. Check the item tooltip after switching slots and after rejoining.

6. As an operator, choose Grad, count 1 and spread 0. Stand outside with open sky, hold right-click, aim at a nearby block and tap left-click. The server checks your line of sight up to 400 blocks. Stay within simulation distance. Try a larger salvo after the first shot.
7. In survival, carry Grad Rocket Packs. A pack contains 40 rounds. Each accepted order spends all its rounds immediately. The tooltip shows the remainder. Creative players need no ammunition. The cooldown covers the launch sequence.

Only operators can launch by default. Use `/gamerule incoming:designator_for_everyone true` in an isolated test world to let non-operators launch too. Reset it to `false` afterwards. **The explosion can damage blocks and players.** Do not use on a public server. Claim protection and friendly-fire rules have not been validated.

Select Shahed, Lancet, cruise missile or B-2 in the editor and carry one matching munition per shot. Lancet circles for 25 seconds by default. The B-2 approaches from a distance. Allow about 40 seconds on a direct route, plus the time for the bomb to fall. The aircraft can make another pass if the first drop would miss. Mark a roof on the map or aim at a point underground through an opening. A conventional bomb follows its entry angle underground and can explode in an open room after crossing solid cover. Watch for a narrow bore and delayed damage below ground. A nuclear payload detonates at the surface. Press **N** to cycle through your flights. Press it again after the last flight or press **Shift** to return. Move the mouse to look around. When the aircraft leaves view, a map shows its track and estimated time remaining. Only nearby terrain is available. Flight continues outside simulation without checking unloaded obstacles. When aimed at an entity through the scope, a Shahed or Lancet follows it while visible in the onboard camera. It keeps the last seen point outside the frame.

Hold the designator in your main hand and left-click a visible target through the onboard camera to redirect a conventional Shahed or make a Lancet dive. To redirect your nearest tracked Lancet, select Lancet, enter the scope first, then hold Shift and left-click. A target less than 140 horizontal blocks from the aircraft starts a dive. A distant target moves the orbit.

**Nuclear strikes are disabled by default.** In a disposable world, an operator can set `/gamerule incoming:nuclear_enabled true`. Choose ICBM or fit a nuclear warhead to the cruise missile or B-2. The latter two require an extra warhead in survival. Set the yield and burst mode where available. Fire twice at the same point, with 3 to 10 seconds between clicks. By default only operators can confirm. Turn the rule off after testing. A surface burst can leave a crater and radioactive deposits. The volume cloud fades before the hazard ends. Use JVM option `-Dincoming.meshClouds=true` for simpler rendering. The flash respects the lightning flash accessibility option.

The server saves fallout and pending terrain damage for up to seven model days. Wind moves the plume. Overhead cover reduces exposure and water rinses off some dust. Hold a Geiger counter to read the rate and accumulated dose. Logging out preserves your dose. Set `/gamerule incoming:block_damage false` before launch to limit terrain damage. Entities may still be harmed. Turning nuclear effects off clears environmental history and pending damage.

For building and the full checklist see [Fabric migration](../FABRIC.md).

## World settings

Operators can adjust the designator limits with `/gamerule`. For example, `/gamerule incoming:max_salvo 7` limits a conventional salvo to seven rounds. The defaults are `incoming:max_salvo 30`, `incoming:max_spread 150`, `incoming:max_yield 100` and `incoming:carrier_nukes true`. These settings affect stored selections. They grant no launch permission. The test build does not import NeoForge configuration files.

## Second key

Only on an isolated server where non-operator testing is intended, enable `incoming:designator_for_everyone` and `incoming:nuclear_enabled`, then set `incoming:nuke_ops_only` to false. A non-operator must review the target twice as above. With other players online, a different living player within 16 blocks must press **period** within 30 seconds. Keep the original designator and settings in hand until confirmation. Changing them cancels the pending order. The server checks payment at confirmation. A sole online player skips the second key. Non-operator orders include at least 90 seconds of warning before the scheduled hit. The two key settings are `incoming:second_key_distance` and `incoming:second_key_window`.

## Targeting map

With the designator in your main hand, press **comma**. North is up. Scroll to sample every 1–64 blocks, use arrows to pan and Space to recenter. Select a cell. Operators can click an unknown cell to request a surface survey. This can generate chunks. Wait for coordinates, then press **Enter** or **FIRE**. Range is up to 4,096 blocks or 2,048 for Grad. The server rechecks the surface, range, permissions and ammunition. For nuclear confirmation reopen the map and select the same column.

For conventional Shahed, Lancet, cruise missile or B-2 orders without linked launchers, **Shift + left-click** adds up to five waypoints. Right-click removes the last. Use an ordinary click for the final target.

## Ground systems

Shahed and cruise missiles taking off from rails can fly away from the target first. They climb and follow a planned route before the final approach. Lancet circles in either direction. The configured hold time and orbit radius vary by up to 20%. Press **N** again to move from the map of an earlier flight to the next available camera.

Operators can choose a launch area with `/incoming salvo grad 4 0 at 1032 225 240 from 1032 8`. The last two values are the launch X and Z. This may generate a large area around the site. Allow up to 30 seconds at normal tick speed for loading. A server restart preserves the order. Stay in the same dimension until firing begins. Use `/incoming clear` to cancel. Two different site chunks can be in use per dimension.

For a mobile launcher, leave flat, open ground behind you and to either side. The designator reuses a nearby trailer of the same type that belongs to you. A new rack takes two seconds to lift. It can turn between salvos. If there is no suitable loaded site, the shot can launch directly.

Use `/incoming clear` to cancel. The first round is spent as soon as the order is accepted. For a paid conventional salvo, later rounds still waiting on loaded launchers return to the online owner. Fixed launcher stock is excluded. Hitting a trailer removes it and can leave pending launches active.

* Place your SAM, leave the top clear and right-click with interceptors. It scans every ten ticks with a clear line of sight. The maximum range is 128 blocks, reduced for smaller radar signatures. It ignores the owner and online teammates. It does not engage Grad rockets, ICBMs or released bombs. Use an empty hand to check status. Two storage slots feed four rails, one round every eight seconds by default. Operators can tune `incoming:sam_rails` and `incoming:sam_reload_seconds`.
* Right-click your fixed launcher with ammunition to load one item per click. It holds nine stacks with one Grad pack per slot. Hoppers can insert compatible ammunition into either device. They cannot extract it. Right-click with the designator to link or unlink. A scoped shot with links assigns a mission to nearby loaded launchers. Pulse redstone to launch. The owner must be online in the same dimension and still have launch permission. Only conventional drones, Lancets, cruise missiles and Grad rockets are supported. Sneak and use the designator in the air to open settings and clear all links.
* A disabled substation cuts power by district. The default radius is 512 blocks. Lanterns, redstone lamps, copper bulbs, glowstone and other electric lights go dark. Restoration starts after 18 game hours by default. A nuclear strike can leave a central district without power until an operator restores it.
* Operators can use `/incoming grid status`, `/incoming grid blackout 8 100 24 512` and `/incoming grid restore`. Use `/incoming grid node add 8 100 24 512` for a map marker, `/incoming grid node list` to find its ID and `/incoming grid node knockout 1` to trip marker 1. The settings are `incoming:grid_node_radius`, `incoming:grid_cascade_speed`, `incoming:outage_ticks` and `incoming:grid_restore_spread_seconds`. Setting the outage duration to zero requires manual restoration.

## Commands and fire

Use `/incoming help` and `/incoming clear`. Players can recall their own conventional aircraft and missiles. Operators can clear active and virtual flights, bursts, fallout history and pending damage. Clearing never repairs terrain. Operators can use `/incoming give`, `/incoming drone at 8 201 24` or `/incoming salvo grad 3 0 look`. Conventional command launches bypass ammunition costs. Nuclear strikes require the designator. The `incoming:blast_fires` game rule enables vanilla explosion ignition when block damage is enabled. It defaults to false.

With block damage and blast fires enabled, Shahed and conventional cruise impacts can spill burning fuel. Flames can return until the fuel runs out. Cover a burning cell with a solid block to smother it. Operator clear stops tracked fuel fires. Fire that spread to other blocks can keep burning. Nuclear pressure can break several exposed layers of glass or masonry. The reduced lightning flash option also disables the nuclear screen flash.

## Burns, radiation and smoke

Looking at a nuclear flash can leave a dark spot in your vision until you die. A wall or turning away can prevent that injury. Temporary dazzle lasts longer in the dark. Hiding lightning flashes suppresses the bright screen and afterimage. It does not prevent eye injury.

A nuclear flash can cause Burns. Equipment, water and fire resistance affect the outcome. A severe burn limits maximum health and can lead to shock. Healing follows world time. Radiation Sickness can appear after a delay, disappear from view during an early interval and progress to weakness and reduced health. Milk cures neither injury. An overhead block can stop black rain while radiation still reaches you from nearby ground. Creative mode skips these injuries.

Three world rules default to true. `incoming:nuke_radiation` controls player exposure. `incoming:nuke_mob_radiation` controls delayed illness in susceptible mobs. Turning this off can still cause immediate damage to mobs. `incoming:nuke_black_rain` affects new detonations. These rules do not erase existing doses.

Fuel fires produce wind-blown volume smoke. Smoke already in the air can linger after the fire goes out. The JVM option `-Dincoming.meshClouds=true` also replaces fuel smoke with particles.

## Blast cover and shader packs

Grad rockets, Shahed, Lancet and cruise missiles can damage blocks over several ticks. The work continues after a normal save and restart. A solid barrier can protect glass and entities behind it. Pressure in an enclosed room can also damage its walls. Turning off `incoming:block_damage` protects terrain. Entities can still take damage.

A nuclear pressure wave may arrive after the flash. A sealed room can keep it out. A window, wooden door or opening can admit pressure. Nearby glass can injure the player. Cover against pressure does not guarantee protection from heat or radiation.

When an Iris shader pack is active, the cloud uses a surface mesh and fuel smoke uses particles. Disable the pack to see the volume shaders.
