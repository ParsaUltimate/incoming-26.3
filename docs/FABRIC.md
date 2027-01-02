# Incoming on Fabric 26.3

**Partial development port.** Use a disposable instance. Do not merge, release or use on an existing world. [English guide](guide/fabric.md) · [Русское руководство](guide/ru/fabric.md)

## Build and run

Use a JDK 25 installation. From the repository root, enter `fabric/`. Run the following commands on Linux. Use `gradlew.bat` in place of `./gradlew` on Windows. Python 3.10+ is only needed for the resource checks.

```sh
python3 resources.py --check
./gradlew clean build
python3 check_jar.py build/libs/incoming-3.13.0-fabric.11-dev.jar
./gradlew runClient
./gradlew runServer
```

Run client and server separately in fresh run directories. A dedicated server requires agreement to the [Minecraft EULA](https://aka.ms/MinecraftEULA). The Linux smoke harness, `./smoke/run.sh`, creates a new temporary checkout and launches a muted client under Xvfb. With `INCOMING_TEST_EULA=accepted` it also starts a loopback server twice in that checkout. Only set this after accepting the EULA. No smoke classes are part of the mod.

The [26.3 migration notes](https://fabricmc.net/2026/09/15/263.html) give release-time versions. The [26.3 example](https://github.com/FabricMC/fabric-example-mod/tree/26.3) and [Fabric Maven](https://maven.fabricmc.net/net/fabricmc/fabric-loom/1.20.2/) support the newer pinned combination of Gradle 9.9.4, Loom 1.20.2, Loader 0.20.1 and Fabric API 0.170.0+26.3. Gradle verifies the distribution SHA-256. Minecraft 26.3 ships with Mojang names. The build uses the non-remapping Loom plugin and no separate mappings dependency.

## Architecture and port boundary

The fork baseline is 367ea798. Its 547 production Java files contain 131,592 lines. 125 files reference NeoForge. Keep the original `mod/` build, assets, 1.21.1 tests and scenarios as the reference until parity. Use `fabric/` for 26.3. The existing NeoForge job cannot validate Fabric. The new workflow builds and inspects a separate artifact. Neither target is a dependency of the other.

* The Fabric main entrypoint registers vanilla resources and play payloads. Only the client entrypoint links screens, mouse, HUD, sound playback and camera code. Three common mixins support burn duration, healing and the vanilla clear-all remedy. Client mixins cover zoom, scrolling, the attack binding and render pipeline access. The old access transformer, NeoForge metadata and legacy mixin config stay out of the JAR.
* Common Java sources are compiled directly from the shared tree where the API permits it. The Fabric weapon table adapts the reference airframes, articles, engines, racks, signatures, handling, sounds and fuel laws. Registration suppliers use Fabric content. The default scale and approach durations still need per-world controls. Several flight and sound paths still use independent constants. Stable weapon IDs and menu order are separate.
* The designator uses the existing loadout codec, hand encoding, Grad burst selection and single nuclear round rule. The receiver checks the actual held item and living, non-spectator sender. World limits are native game rules. Clients receive limits at join and on change. Grad checks the game-master permission or an explicit world opt-in. This narrower default avoids enabling destructive actions for every player while protections are incomplete. There is no negotiated version handshake. Do not mix builds.
* Target readout is a client-only 400-block ray with block occlusion and entity selection. The wheel hook runs at hotbar selection after SDL dispatch. The first-person FOV hook uses the default 4× zoom. The editor uses native widgets and no text fields. Continuous distant imagery and full camera compensation remain open.
* `resources.py` generates modern item definitions and converts vanilla crafting fallbacks and their advancements. Keep the original Create recipes in the reference tree. Restoring Create recipes requires conditions on both recipes and unlocks. The pack retains sound recordings, textures, translations, notices and licenses. The flight renderer reads the original OBJ meshes during resource reload and submits textured quads through the 26.3 extraction pipeline. The reference shader pipeline is still pending.
* GPL-3.0-only applies to Incoming. See [LICENSE](../LICENSE), [sound credits](../SOUND-CREDITS.md) and the original [asset notices](../mod/src/main/resources/META-INF/ASSET-NOTICES.txt). Preserve third-party notices in packaged builds.

## Flight and targeting

A scope click sends the weapon ID or the empty Grad request. The server ray casts up to 400 blocks through loaded terrain. A sighted entity can become a moving target for a Shahed or Lancet. One ephemeral camera attachment per operator carries a projectile UUID, direction and timestamp. The server checks ownership, a ten-tick expiry, the reference 25° half-angle, range, block occlusion and a 3,000-block chase allowance. Only a tracked projectile can receive camera updates. On a camera click, the server casts a ray from the drone through loaded terrain up to 1,024 blocks. An authorized operator holding a designator can redirect a conventional Shahed or dive a Lancet. A Lancet can also receive a fresh scoped aim point. No client chooses damage or supplies an authoritative impact.

Press N to cycle owned flights. Shift exits. Mouse input rotates the onboard view independently of player aim. During tracking loss a tactical map follows the same UUID. The server sends up to 128 flight records every five ticks to each operator in the same dimension. The client estimates velocity from the server timestamps. ETA is approximate. Terrain comes from loaded client chunks only. The original cinematic transitions, separate ICBM instruments and remote terrain tiles are pending.

The north-up map samples 81 × 81 client columns. The server resolves each selected surface, checks range, border and permissions and validates an optional list of up to five waypoints. A game master can request one missing column at a time. This can generate terrain. The nominal range is 4,096 blocks or 2,048 for Grad. Shot type, height, route length and surface readiness can reduce it. Map and scope share inventory, cooldown and nuclear review logic. The review window is 60–200 ticks. With non-operator access enabled, another nearby player must confirm while both are online. The single-player exception and command privileges are detailed in the guide.

Mobile and fixed launchers share the reference rail geometry, 40-tick lift, five-tick hold and per-cell queue. A heading change over 15° restarts deployment only on a quiet rack. The queue is transient. Pending entities store their own delay. Fixed launchers send only the visual rack state to tracking clients. The Fabric renderer submits the original trailer, pad and rail models through the 26.3 render states and uses the original Grad OBJ. Mobile sites use the reference 12 candidate positions, 96-block reuse box, nine support samples, open sky, fluid checks and a budget of 20,000 cells for the launch sector. The nearest clear matching rack wins. A new guided rack can turn up to 90° to find an exit. The fixed pad checks all rails before spending stock. Without a suitable mobile site a direct start is still possible.

An operator can append `from x z` to a conventional salvo with a target specified by `at x y z` or `look`. The ordered site is distinct from a player-following trailer. Save data records the site, target, owner, order and clock. Two site regions per dimension can be active concurrently, with one order per origin chunk. This Fabric limit bounds world generation. A nonpersistent ticket covers a 15 × 15 entity-ticking region plus the vanilla simulation margin. The server waits up to 600 ticks for the search area, then needs at least the marked chunk to tick. The issuing player must remain online with game-master permission in the same dimension. After launch, the saved clock keeps the area active for the queued shots and prevents a second launch on restart. B-2 orders use the selected origin, further work is needed for the original approach from that heading.

Shahed and cruise missile controllers use the shared steering, speed, altitude, pitch, terrain corridor, dive and missile popup laws. Lancet uses the shared climb and orbit models, varying orbit duration and radius, lead and missed-approach logic. The flight state records angular rates, phase, altitude filter, mission range and weapon-specific settings across detachment and reload. The controller spends range on movement. Guided rail departures follow a 96-block arming gate and a planned approach, with seeded lanes for salvos. Short direct airborne starts inside the turn circle can start on the dive angle. The unmodified terrain sensors see ready chunks only. The original asynchronous disk and generator survey, full distant approach from a missing site, wind drift on guided airframes and separation debris are pending.

The first paid round is committed on acceptance. Clearing loaded and detached projectiles returns subsequent unignited conventional rounds to online owners. Commands, creative orders, fixed launcher stock and nuclear launches do not receive this refund. The smoke test clears twice and checks the remaining pack count after each clear.

When movement leaves simulation, eligible projectiles detach into per-level SavedData. Each retains UUID, trajectory, remaining delay and route progress. The level tick advances them round-robin with a soft 2 ms budget. An approach or survey can hold one of eight temporary ticket centers per level. Each ticket lasts 100 ticks. The approach renews the ticket across reattachment. A high ballistic arc waits until the final 100 ticks to request the destination. Arrival waits for the impact area. For Grad, the approach ticket follows the descending path at the requested height, including wind and round dispersion. There is no forced corridor of chunks. Detached flight cannot see unloaded obstacles or receive live camera control. Admission checks the current detached backlog against 512. This does not bound every queued live entity.

## Bunker penetration

The B-2 starts in virtual flight 9,745 blocks from a direct target, or that far before the first waypoint. The planned run lasts 40 seconds at game scale. The controller reads the loaded surface, steers through an approach entry, predicts the release window with the shared BombDrop solver and keeps flying when a drop would miss. In ticking terrain the carrier banks and climbs away. A detached carrier is retired at release. The bomb inherits the carrier velocity and a wind snapshot. Nose sweeps, gravity and drag determine the entry velocity used by the drill. A point at least four blocks below the surface can guide the bomb during descent. A map order targets the surface. The carrier and payload preserve their mission budget, angular rates and drift across reloads. B-2 telemetry accepts up to 45,000 blocks to cover the distant lead and operator route. Other weapons retain the 8,192-block bound.

Conventional B-2 bombs use the final fall direction and speed. A loaded block path integrates the shared material law over collision shapes, including fluids and voids. The server advances 0.05 seconds at a time, clears completed bore steps and tests bodies along each segment. Reloading replans from the saved direction, speed and accumulated solid length. The bomb retains its blast progress while the cavity, rubble and surface bowl advance one horizontal slice per tick. The depth estimate uses the lower median of eight neighboring columns. Storage blocks and impenetrable materials are protected. The immediate entity impulse uses a scaled vanilla explosion. Nuclear payloads detonate at ground contact.

## Terrain, exposure and rendering

A burst records soil, location, wind and clock state. A pressure shell tests nearby entities for cover. A separate queue processes crater and surface damage in available chunks, including after restart. It uses the shared crater, pressure and thermal models. Work is checked between batches at 192 units, 64 scans or 2 ms per level tick. The deadline is soft. A single column can exceed the budget. Events expire after seven model days. Unavailable columns can expire unfinished. Disabling block damage discards queued terrain work. Disabling nuclear effects clears event history on tick.

The material pass reads the original block tags and pressure thresholds. It checks up to 64 vertical positions beneath the exposed top outside the crater. Surviving cover, liquids, block entities and natural ground stop the scan. This approximates shielding. It lacks lateral pressure transport, the complete underground solver, full tree fall geometry and reconstruction of rubble. The HUD uses five visibility samples, atmospheric transmission and the original exposure decay. A sealed roof blocks direct glare. Post-processing, retinal effects and the full distant sightline calculation are pending.

With fire and block damage enabled, Shahed and conventional cruise impacts feed a bounded ignition queue and persistent fuel pools. The pulse visits at most 256 air cells per level tick and 40,000 per event. The pool packet carries at most 64 positions plus a smothered mask. The server sends changes and a periodic refresh to players within 400 blocks. Fire can fall, relight or be smothered. Pulse work remains in memory. Pool state uses SavedData. The game supplies flame blocks. Client particles and positional sound use the remaining burn fraction. The fuel shader integrates soot along up to ten overlapping segments per fire. The shared emission history and wind model carry old smoke downwind after suppression. Each fragment takes up to 16 samples. Extraction stops accepting sources after 240 segments and drops tails older than 50 seconds. The mesh option switches these plumes to particles. Full scene lighting, depth clipping inside smoke and the reference audio mix are pending.

Grid state uses per-dimension SavedData and the shared district, outage and repair models. The client uses the original unlit block assets. Chunk lifecycle callbacks queue loaded sections for lighting changes, including saved dark lamps loaded after restoration. Every level tick processes up to 16 chunks. Operator markers and substation blocks trigger cascades. Placing independent lights inside a dark district, transitions during unload and multiple overlapping outages need further runtime coverage. Node commands manage map markers. Physical substation blocks are discovered in the loaded impact area.

A visible flash can leave a dark spot in the visual field. The server uses eye position, head rotation, local light, weather and the shared eye injury model. The persistent `incoming:retina` attachment holds up to eight spots. Fabric synchronizes it only to the affected player and discards it on death. A separate message starts temporary bleaching and an afterimage. Hiding lightning flashes suppresses transient effects. The afterimage uses a sampled glow and GUI alpha blending. The original additive blend, exact zoom projection, scattered light in shelter and distant terrain profile are pending. The short visibility test assumes clear air beyond the last loaded segment.

Prompt exposure uses the original material densities and partial block volumes. The game samples up to 64 blocks toward the burst plus two sky paths. Flash burns use equipment, water, fire resistance and a local line test up to 128 blocks. Burn duration follows world time. The illness marker uses the original sickness stages, fate, health cap and regeneration rules. Milk preserves both injuries. Fallout uses 40 paths to surrounding sources. A narrow roof stops black rain but can leave the sides exposed. Loaded susceptible mobs are sampled in passes at least 200 ticks apart. Pulse and mob work share a soft 1 ms budget with up to 32 subjects per tick. Collecting the snapshot can exceed this budget. The snapshot and pending subjects do not survive a restart. Mob samples use the position at processing time. Late arrivals, interrupted passes, sleep during exposure and mixed overlays need more coverage.

Fabric persists personal dose and contamination across logout. Death starts a fresh attachment. The counter reports rate and accumulated dose. The operator clear command removes virtual and active shots and pending environmental work. It cannot restore blocks or erase individual dose.

The 26.3 RenderPearl pipeline ray marches the ring, dome, column and skirt of the shared MushroomModel in GLSL. Missing shapes before ignition and after dissipation produce no geometry. The JVM flag `-Dincoming.meshClouds=true` selects the surface mesh on startup. Post-processing, smoke outside fuel fires and shader-pack integration remain open. The impact channel schedules delayed recordings near conventional hits. Vanilla explosions still have immediate sound. Client limits include 48 emitting projectiles and 16 engine loops.

## Feature checklist

| Area | Available for testing | Remaining work before acceptance |
| --- | --- | --- |
| Registration and data | 14 items, four placeable blocks, 19 unlit variants, three block entity types, creative tab, three components, 56 sounds, two status effects, seven particle types, 12 recipes and unlocks | Remaining entities, data maps, particle providers and data migration |
| Designator | Settings, zoom, selection, lock cue, survey, map pan and routes | Full reference screen, distant tile streaming, aircraft and player lists |
| Shahed, Lancet, cruise missile | Scoped and map orders, ammunition, conventional routes, gimballed drone targeting, Lancet orbit, terrain following in loaded chunks, missile popup, staged rail departure, virtual flight, distant telemetry and camera cycling | Unloaded terrain survey, drift and long-range approach tuning, distant terrain tiles, cross-dimensional tracking |
| Grad | 40-round packs, physical tubes, timed salvo, partial pack refunds on abort, wind, virtual flight, save and restore, OBJ flight and launch cue | Full staged impacts and propagation |
| B-2 and bunker bomb | Distant carrier, waypoint approach, simulated release window, banking departure, wind, angled bore, void sensor, staged cavity, crushing and surface breakout | Recall, retargeting, variable flight scale, fracture, chimney collapse, ground shock and debris |
| ICBM and carrier warheads | Review, optional second key, timed arc, pressure wave, crater, trinitite, rain, contamination, burns, retinal damage, illness, material shielding, Geiger and deferred column work | Full blast field, thermal transport, distant terrain shadows and late delivery comparison |
| SAM, sirens and launchers | Radar and loaded LOS, online teams, interceptor assignment, reload, hoppers, warnings, links, redstone, mobile and fixed rack animation, ordered sites and launch sector checks | Remote tracks, radar display, offline teams, multi-battery scheduling, reload animation and offline launch policy, launcher loss during a salvo and moving structures |
| Terrain and power | Grid nodes, district cascades, damage-based restoration, 19 lamp pairs, tagged pressure damage, fuel pools and ignition | Redstone edge cases, player-built power, original structural solver and persistent pulse traversal |
| Visuals and sound | Camera, OBJ parts, warning and engine loops, Doppler, trails, delayed impacts, flash, volume cloud and fuel smoke | Shader reload matrix, other GPU passes, cinematic camera, reference audio mix and replay |
| Multiplayer and commands | Server-checked play payloads, permissions, give, clear, conventional commands and synchronized limits | Protocol negotiation, remaining commands and payloads, abuse tests and modded protection checks |
| State | 23 game rules, entity, inventory, virtual flight, event, world time and dose data | Complete configuration and legacy import, crash recovery and upgrade tests |

World compatibility is unverified. The 1.21.1 alias and old namespace migration code relies on NeoForge registry and load hooks. Retaining identifiers does not restore the missing data types or entities. No automatic conversion runs. A future importer needs backed-up fixture worlds, explicit registry and NBT conversion, validation of missing IDs and save/reload assertions before use.

## Optional integrations

The [Modrinth version API](https://docs.modrinth.com/api/operations/getprojectversions/) was queried for Fabric and 26.3. These are discovery results only. No integration is enabled, required or tested. A missing matching listing is not proof that no implementation exists elsewhere.

| Project | Matching listing observed | Integration still needed |
| --- | --- | --- |
| Create / Create Fabric | None under either slug | Recipe conditions, automation |
| Sable / Create Aeronautics | None under queried slugs | Sub-level transforms, targeting and damage |
| Distant Horizons | 3.5.0-26.3 | Validate API, depth and tile cleanup |
| LOD Server Support | v0.26.0-beta.1+fabric+mc26.3 | Terrain, synchronization and backpressure |
| Voxy / Roxy | Voxy 0.2.21-beta, no Roxy match | Test native Fabric Voxy separately from the NeoForge bridge |
| Sodium / Iris | mc26.3-0.9.4-fabric and 1.12.3+26.3-fabric | Verify vanilla frames first, then depth, render passes, pack reloads and costs |
| Flashback / Lithium | 0.50.0 and mc26.3-0.26.6-fabric | Replay seeking, entity ticking and chunk regression tests |

## Verification scope

The development build runs 583 selected JUnit cases, including original model tests and Fabric packet and limit checks. The reference harness remains in `mod/`. Run the following from `fabric/` on Linux with Xvfb and software graphics installed. Set the EULA variable only for disposable worlds after accepting the Minecraft EULA.

```sh
export INCOMING_TEST_EULA=accepted
./smoke/run.sh --pair
./smoke/run.sh
./smoke/run.sh --salvo
./smoke/run.sh --range
./smoke/run.sh --site
./smoke/run.sh --course
./smoke/run.sh --bomber
./smoke/run.sh --weapons
```

* The pair test connects two non-operator clients to a loopback server. It checks one payment, ownership and visibility on both clients. Offline-mode test connections do not test production authentication.
* The single-client test covers startup, editor, settings clamp, permission denial, scoped Grad, payment, seven distinct tubes, impact, cancellation with a single three-round refund, linked redstone launch, cloud geometry submission, map and camera. Audio is muted. Geometry submission alone cannot verify pixels.
* The site test restarts before launch and again with four rockets on the trailer. It checks the saved mark, the original four UUIDs, ignition, cleanup and absence of a loaded corridor. The course test follows Shahed and cruise missiles from physical rails through ignition, boost, climb, cruise, terminal guidance and damage to two glass targets. One regression involved a target ticket expiring as the B-2 bomb reached the ground. Detached approaches now renew the target reservation even if terrain still appears ready.
* The salvo test reloads 30 shots and device inventories. The range test restarts a two-waypoint 1,024-block flight, checks UUID, impact and cleanup, and restores a separate event with unfinished terrain work. A follow-up salvo checks that all eight Grad rounds reappear near their individual approaches at a nominal 1,984 blocks. A separate 800-tick ICBM arc must reach a distant glass target, damage it and create a burst event. The dose comparison advances model time and uses a simulated player in open air, under a narrow roof and inside a stone enclosure.
* The bomber test saves during virtual cruise and again during the fall. It verifies both identities and the remaining travel time, requires one surface burst and checks that a distant column on the route stays unloaded.
* The weapon test checks a Lancet hitting an intervening wall separately from the unobstructed approach. It covers air defense, hoppers, outages, conventional orders, bomb release, angled penetration, a void behind a slab, bedrock, saved drilling and cavity state, the block damage switch, nuclear rules and terrain, commands, camera ownership and targeting rays, Lancet dive and key validation. It also checks lamp property round trips, grid commands, fuel spill serialization, relighting, suppression, cleanup, block tags and four layers of glass above a shield. A simulated player tests the effect of an iron wall, gaze direction, retinal damage, burns, milk, reduced health and blocked healing. A cow and a zombie exercise mob susceptibility.

Inspect the [Fabric workflow](https://github.com/ParsaUltimate/incoming-26.3/actions/workflows/fabric.yml) for the result on each commit. Independent local probes also exercise a 100-round save and a yield-100 slab. Single-run timings are environment-specific. Comparative tick time, network traffic, GPU frame time, audio and visual parity remain open. Port the remaining original GameTests, scenario runners and scene comparisons before release.
