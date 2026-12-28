# Incoming on Fabric 26.3

**Partial development port.** Use a disposable instance. Do not merge, release or use on an existing world. [English guide](guide/fabric.md) · [Русское руководство](guide/ru/fabric.md)

## Build and run

Use a JDK 25 installation. From the repository root, enter `fabric/`. Run the following commands on Linux. Use `gradlew.bat` in place of `./gradlew` on Windows. Python 3.10+ is only needed for the resource checks.

```sh
python3 resources.py --check
./gradlew clean build
python3 check_jar.py build/libs/incoming-3.13.0-fabric.2-dev.jar
./gradlew runClient
./gradlew runServer
```

Run client and server separately in fresh run directories. A dedicated server requires agreement to the [Minecraft EULA](https://aka.ms/MinecraftEULA). The Linux smoke harness, `./smoke/run.sh`, creates a new temporary checkout and launches a muted client under Xvfb. With `INCOMING_TEST_EULA=accepted` it also starts a loopback server twice in that checkout. Only set this after accepting the EULA. No smoke classes are part of the mod.

The [26.3 migration notes](https://fabricmc.net/2026/09/15/263.html) give release-time versions. The [26.3 example](https://github.com/FabricMC/fabric-example-mod/tree/26.3) and [Fabric Maven](https://maven.fabricmc.net/net/fabricmc/fabric-loom/1.20.2/) support the newer pinned combination of Gradle 9.9.4, Loom 1.20.2, Loader 0.20.1 and Fabric API 0.170.0+26.3. Gradle verifies the distribution SHA-256. Minecraft 26.3 ships with Mojang names. The build uses the non-remapping Loom plugin and no separate mappings dependency.

## Architecture and port boundary

The fork baseline is 367ea798. Its 547 production Java files contain 131,592 lines. 125 files reference NeoForge. Keep the original `mod/` build, assets, 1.21.1 tests and scenarios as the reference until parity. Use `fabric/` for 26.3. The existing NeoForge job cannot validate Fabric. The new workflow builds and inspects a separate artifact. Neither target is a dependency of the other.

* The Fabric main entrypoint registers vanilla resources and eight play channels. Only the client entrypoint links screens, mouse, HUD, sound playback and camera code. Three client mixins cover zoom, scrolling and the attack binding. The old access transformer, NeoForge metadata and legacy mixin config stay out of the JAR.
* Common Java sources are compiled directly from the shared tree where the API permits it. The Fabric weapon table currently carries the subset required for loadout editing and the sound curve. Reconcile the flight constants with the full table before release. Stable weapon IDs and menu order are separate.
* The designator uses the existing loadout codec, hand encoding, Grad burst selection and single nuclear round rule. The receiver checks the actual held item and living, non-spectator sender. World limits are native game rules. Clients receive limits at join and on change. Grad checks the game-master permission or an explicit world opt-in. This narrower default avoids enabling destructive actions for every player while protections are incomplete. There is no negotiated version handshake. Do not mix builds.
* Target readout is a client-only 400-block ray with block occlusion and entity selection. The wheel hook runs at hotbar selection after SDL dispatch. The first-person FOV hook uses the default 4× zoom. The editor uses native widgets and no text fields. Far terrain, movement compensation for other cameras and full targeting remain open.
* `resources.py` generates modern item definitions and converts vanilla crafting fallbacks and their advancements. Keep the original Create recipes in the reference tree. Restoring Create recipes requires conditions on both recipes and unlocks. The pack retains sound recordings, textures, translations, notices and licenses. The flight renderer reads the original OBJ meshes during resource reload and submits textured quads through the 26.3 extraction pipeline. The reference shader pipeline is still pending.
* GPL-3.0-only applies to Incoming. See [LICENSE](../LICENSE), [sound credits](../SOUND-CREDITS.md) and the original [asset notices](../mod/src/main/resources/META-INF/ASSET-NOTICES.txt). Preserve third-party notices in packaged builds.

The local map samples 81 × 81 surface columns from loaded client chunks. A `map_shot` carries a weapon ID and a column. The server ignores the supplied height and checks the current surface, ticking status, 400-block range, world border and permissions. Map fire can target behind obstacles. Scope and map share the same inventory, review and cooldown path. The `clear_links` channel only clears the held designator's launcher list.

## Experimental Grad path

The scoped attack binding sends an empty `incoming:fire_grad` request. The server checks the used stack, permission, cooldown, limits, inventory and line of sight. It derives the aim point from the player's current view. This reduced protocol omits the original map, aircraft, waypoints and launch-origin fields. The separate `incoming:fire` request carries a weapon ID to reject stale selections for the other weapons.

A salvo queues one persistent `incoming:rocket` per round. Each launch uses the shared Ballistics, Wind and atmospheric models. The queued delay, origin, aim point, starting velocity, elapsed ticks and wind state survive save and reload. The server sends vanilla entity updates. The renderer uses the original spin, textured meshes and emissive nozzle. The launch sound uses the original event with vanilla attenuation.

The temporary launcher is two blocks above eye level. Launch requires loaded terrain between player and dispersed target including a margin. The active area can be smaller than the 400-block sight. Rockets discard at the edge of entity ticking or when the path ends. No tickets, virtual travel, refunds on exit, direct entity hits or original staged blast yet. Block and fluid contact use a temporary strength-2 vanilla TNT-style explosion. This can damage the world. Only use disposable worlds.

## Additional flight paths

`INCOMING_TEST_EULA=accepted ./smoke/run.sh --weapons` tests five more server orders in an isolated forced range. The fixture shortens Lancet orbit to two seconds and ICBM flight to 200 ticks. It requires flight, target damage, bomb release, rejection while nuclear weapons are off, and trinitite after enabling them. Orders enter at the server launch function. This does not test every input, inventory or permission path.

The flight entities persist intent, timing and movement in vanilla saves. The default ICBM takes 1,800 ticks. The guided weapons and B-2 use simplified paths inside active chunks. Nuclear review uses two clicks. An optional non-operator path also requires a second nearby player when others are online. The order expires or cancels on disconnect, changed equipment, changed limits or revoked permission. A second key sends no identity or coordinates. The server takes ammunition on commitment. Queued carrier launches have a 90-second warning for non-operators. Loaded-area limits still apply. A local event persists for 2,400 active ticks, checks at most 128 crater cells per tick, caps radius at 24 blocks and applies temporary weakness near exposed ground bursts. Air bursts move up 24 blocks. These scaled effects keep early tests bounded. The client samples the shared cloud model and submits a torus, dome, stem and dust with evolving heat and opacity. It has no volumetric integration or reference post-processing. The camera follows a tracked entity launched by the local player in this session.

The impact channel carries one position and strength per conventional hit. Nearby clients schedule the custom blast recording by sound travel time. Original smoke, flame and fireball frames use the 26.3 sprite atlas. Client limits are 48 emitting projectiles and 16 simultaneous engine loops. These effects coexist with vanilla explosions. Vanilla blast sound is still immediate. Fallout uses the shared wind and decay model at ten model metres per block inside a bounded area for the lifetime of the event. A sky check attenuates exposure. Persistent contamination and accumulated dose are pending.

## Feature checklist

| Area | Implemented in the Fabric target | Work remaining before acceptance |
| --- | --- | --- |
| Registries and crafting | 14 item IDs, four blocks and three block entity types, creative tab, 3 components, 56 sounds, 7 particle types, 12 recipes and unlocks | Unlit blocks, remaining entities and block entity types, radiation effects, data maps and remaining particle providers |
| Designator | Settings, scope, weapon selection, loaded block/entity range, lock cue and local surface map | Full screen, distant tiles, map panning, waypoints, aircraft and player selection |
| Shahed-136, Lancet, cruise missile | Scoped orders, ammo, orbit, terminal dive, active-area impacts | Retargeting, full guidance, terrain following and virtual flight |
| Grad | Scoped order, 40-round packs, timed salvo, flight, wind, save data, OBJ rendering, launch cue, vanilla impact | Rack, virtual flight, abort and refunds, staged blast, trails, audio propagation |
| B-2 and bunker-buster | Carrier, bomb release, ammo, limited penetration | Release solver, material-specific drilling and staged blast |
| ICBM and nuclear warheads | Operator review, optional second key, carriers, timed arc, local blast, scaled crater, pressure, local fallout and Geiger readout | Two real clients, actual blast field, thermal effects, long-lived fallout, shielding and late chunk delivery |
| SAM, sirens and fixed launcher | Radar signatures, loaded LOS, online teams, interceptor, rack, timed reload, two and nine storage slots, hoppers, owner checks, warnings, links and redstone | Radar display, remote tracks, coordination among batteries, offline teams, reload animation and offline launcher policy |
| Terrain and grid | Scaled crater, trinitite, local substation outages and lamp restoration | Ticket lifecycle, staged destruction, spreading fuel fires, district-wide cascades, other lights and deferred chunk updates |
| Client effects and audio | Scope HUD, N camera, OBJ flight parts, warning sounds, Doppler loops, trails, impact sprites, delayed sound, flash and procedural cloud | Cinematic camera, GPU volume passes, shader reloads, volumetric smoke, full propagation and replay |
| Multiplayer and commands | Loadout C2S, limits S2C, scoped fire C2S, impact S2C, game-rule permissions, give, clear and conventional strike commands | Remaining reference messages, protocol negotiation, remaining command branches, join/leave cleanup, multi-user and anti-abuse tests |
| World settings and persistence | Seventeen game rules, flight entity and item codecs | Other settings, attachments, SalvoData, VirtualFlights, NuclearEvents, WorldClock, PowerGrid and RuinProgress codecs and upgrade tests |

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

The Fabric suite reuses compatible model, propagation, district, LOD flow and loadout tests and adds packet and policy tests. The original harness remains in `mod/`. Port the remaining material, weapon and exposure fixtures, then the original GameTests and trajectory baselines. Preserve the no-synchronous-chunk-load rules and per-tick deadlines. The old client scenario, multiplayer, log scanner and scene comparison scripts need Fabric run paths and scenario entrypoints. Do not use the deployment, release or personal instance scripts.

There are no comparative tick, GPU, heap, network or large-salvo measurements. No visual or sound parity claim is supported.

### Recorded checks

The [Fabric verification run on 96ca4d8](https://github.com/ParsaUltimate/incoming-26.3/actions/runs/52135593771) built the Loom JAR and checked its metadata, classes, model definitions, licenses and 56 sound events. The test server loaded the recipes, placed trinitite and stored a salvo limit of seven. A second start confirmed both the block and the limit. Under Xvfb, OpenGL initialization failed and the client used Mesa software Vulkan. It reached the title and opened the designator editor after resource reload. The narrator library was absent. The harness checked the lock sound event by ID with host audio muted. It did not assess audible quality or frame quality.

Direct Java 25 compilation with Mojang's 26.3 client and Fabric API 0.170.0+26.3 ran 265 JUnit tests successfully. This count covers the selected suite, not the entire reference suite. The smoke harness additionally probes a loopback connection by giving a non-operator a designator, requesting 99 Grad rounds and requiring an authoritative seven-round item update. Look for `INCOMING_SMOKE_SERVER_CLAMP` in the job log to verify that assertion on a given commit.

The [Grad multiplayer run on 4403139](https://github.com/ParsaUltimate/incoming-26.3/actions/runs/52238872280) passed. A non-operator joined, received the seven-round limit and requested 99 rounds. The item synchronized with seven. The first attack was denied and preserved 80 rounds. After the server enabled launches, the second attack created seven rockets and left 73 rounds. The client tracked a visible rocket, the server observed flight and damage to a glass target, and the tracked rounds cleared. The client ran with software rendering and muted audio. This is a single loopback player.

The expanded local Loom suite ran 277 tests with zero failures. A separate local test saved 30 rounds with three in flight and restored the same counts. It exposed two faults in the first Grad build. Pending rounds became visible on reload and rounds could freeze in loaded chunks outside entity ticking. The fix restores visibility from flight data and discards rounds at that boundary. The follow-up test removed 95 glass blocks and cleared all rounds in 371 sampled ticks. The median server tick took 1.10 ms, the 95th percentile 3.56 ms and the maximum 38.29 ms. Chunk preparation also produced overload warnings of up to 2.92 seconds before sampling. This was one synthetic run with four processors exposed to Java and a 1,800 MiB heap limit. It does not establish performance parity.

For a repeatable variant, run `INCOMING_TEST_EULA=accepted ./smoke/run.sh --salvo` in `fabric/` after accepting the EULA. The harness runs two disposable servers, keeps the test range active and samples from the first tick observing all 30 restored rounds through cleanup. The test measures the interval between Fabric's start and end server tick events. Glass damage and timings vary with the world and machine.

The [camera run](https://github.com/ParsaUltimate/incoming-26.3/actions/runs/52325183316) observed the Lancet camera and its return to the player. The server range exercises command launch and cancellation. The extended smoke fixture checks hopper insertion, rejected ammunition, timed rail loading and limits, and nine partial Grad packs on reload. The second-key test uses two Fabric simulated players with a separate queue. It checks self-confirmation, range, changed settings, nearby acceptance, one-time use and delayed launch. This is separate from the single connected client.

The [map and fixed launcher run](https://github.com/ParsaUltimate/incoming-26.3/actions/runs/52250768487) passed on f52ac5f. The loopback client selected a cell with the SDL left mouse binding and pressed Enter. The server checked a Lancet in flight, its exact surface target and the spent round. The launcher test observed the redstone edge and consumption of a stored Shahed.

The [first six-weapon run](https://github.com/ParsaUltimate/incoming-26.3/actions/runs/52248793171) passed on 9f722c4. The client tracked a burst for 40 ticks from a server-injected carrier order. The dedicated range also checked the five non-Grad launches. No screenshot or audible comparison was made.

Local device probes observed a Lancet intercepted before its dive, one interceptor consumed, a powered lamp darkening and relighting on recovery, and a queued cruise missile and SAM stock surviving a restart alongside 30 Grad rockets. The test shortens the outage to 60 ticks. The loopback test also programs a launcher as a connected player and checks the redstone launch and payment. The device tests use fixture calls for setup. They do not cover every interaction through the GUI.
