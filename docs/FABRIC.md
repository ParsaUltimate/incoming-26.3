# Incoming on Fabric 26.3

**Partial development port.** Use a disposable instance. Do not merge, release or use on an existing world. [English guide](guide/fabric.md) · [Русское руководство](guide/ru/fabric.md)

## Build and run

Use a JDK 25 installation. From the repository root, enter `fabric/`. Run the following commands on Linux. Use `gradlew.bat` in place of `./gradlew` on Windows. Python 3.10+ is only needed for the resource checks.

```sh
python3 resources.py --check
./gradlew clean build
python3 check_jar.py build/libs/incoming-3.13.0-fabric.1-dev.jar
./gradlew runClient
./gradlew runServer
```

Run client and server separately in fresh run directories. A dedicated server requires agreement to the [Minecraft EULA](https://aka.ms/MinecraftEULA). The Linux smoke harness, `./smoke/run.sh`, creates a new temporary checkout and launches a muted client under Xvfb. With `INCOMING_TEST_EULA=accepted` it also starts a loopback server twice in that checkout. Only set this after accepting the EULA. No smoke classes are part of the mod.

The [26.3 migration notes](https://fabricmc.net/2026/09/15/263.html) give release-time versions. The [26.3 example](https://github.com/FabricMC/fabric-example-mod/tree/26.3) and [Fabric Maven](https://maven.fabricmc.net/net/fabricmc/fabric-loom/1.20.2/) support the newer pinned combination of Gradle 9.9.4, Loom 1.20.2, Loader 0.20.1 and Fabric API 0.170.0+26.3. Gradle verifies the distribution SHA-256. Minecraft 26.3 ships with Mojang names. The build uses the non-remapping Loom plugin and no separate mappings dependency.

## Architecture and port boundary

The fork baseline is 367ea798. Its 547 production Java files contain 131,592 lines. 125 files reference NeoForge. Keep the original `mod/` build, assets, 1.21.1 tests and scenarios as the reference until parity. Use `fabric/` for 26.3. The existing NeoForge job cannot validate Fabric. The new workflow builds and inspects a separate artifact. Neither target is a dependency of the other.

* The Fabric main entrypoint registers vanilla resources and two play channels. Only the client entrypoint links screens, mouse, HUD, sound playback and camera code. Only the two client mixins apply. The old access transformer, NeoForge metadata and legacy mixin config stay out of the JAR.
* Common Java sources are compiled directly from the shared tree where the API permits it. The Fabric weapon table currently carries the subset required for loadout editing and the sound curve. Reconcile it with the full table before enabling launches. Stable weapon IDs and menu order are separate.
* The designator uses the existing loadout codec, hand encoding, Grad burst selection and single nuclear round rule. The receiver checks the actual held item and living, non-spectator sender. World limits are native game rules. Clients receive limits at join and on change. Launch authorization is still absent. There is no negotiated version handshake. Do not mix builds.
* Target readout is a client-only 400-block ray with block occlusion and entity selection. The wheel hook runs at hotbar selection after SDL dispatch. The first-person FOV hook uses the default 4× zoom. The editor uses native widgets and no text fields. Far terrain, movement compensation for other cameras and full targeting remain open.
* `resources.py` generates modern item definitions and converts vanilla crafting fallbacks and their advancements. Keep the original Create recipes in the reference tree. Restoring Create recipes requires conditions on both recipes and unlocks. The pack retains sound recordings, textures, translations, notices and licenses. Legacy OBJ meshes and shader programs stay in the source tree pending renderer work.
* GPL-3.0-only applies to Incoming. See [LICENSE](../LICENSE), [sound credits](../SOUND-CREDITS.md) and the original [asset notices](../mod/src/main/resources/META-INF/ASSET-NOTICES.txt). Preserve third-party notices in packaged builds.

## Feature checklist

| Area | Implemented in the Fabric target | Work remaining before acceptance |
| --- | --- | --- |
| Registries and crafting | 11 item IDs including trinitite, one block, creative tab, 3 components, 56 sounds, 6 particle types, 9 recipes and unlocks | SAM, substation, fixed launcher, unlit blocks, entity and block entity types, radiation effects, data maps and particle providers |
| Designator | Settings, scope, weapon selection, loaded block/entity range and lock cue | Full screen, map, waypoints, camera, aircraft and player selection, targeting and launch |
| Shahed-136, Lancet, cruise missile | Item and selection data | Strike orders, launch, loiter, flight, retargeting, virtual flight, impacts |
| Grad, B-2, bunker-buster | Items, burst defaults, shared breach model | Ammunition consumption, scheduling, flight, bomb release and penetration |
| ICBM and nuclear warheads | Items, limits, original shared model calculations | Two-key review, carrier simulation, detonation, cloud, flash, thermal effects, fallout, radiation and late chunk delivery |
| SAM, sirens and fixed launcher | Interceptor item, sound registrations and launcher-link codec | Radar, intercepts, alarms, storage, automation, redstone, permissions |
| Terrain and grid | Trinitite, district math, damage definitions | Work queues, ticket lifecycle, destruction, fire, crater, restoration, blackout, chunk lighting and save hooks |
| Client effects and audio | Scope HUD, lock cue, shared propagation and sonic models | Camera routing, OBJ baking, extraction and GPU passes, shader reloads, smoke, Doppler engine loops, distance delay and replay |
| Multiplayer and commands | Loadout C2S, limits S2C, vanilla game-rule permissions | Other 12 C2S and all 32 original S2C messages, protocol negotiation, command tree, join/leave cleanup, live multiplayer and anti-abuse tests |
| World settings and persistence | Four game rules and item codecs | Other settings, attachments, SalvoData, VirtualFlights, NuclearEvents, WorldClock, PowerGrid and RuinProgress codecs and upgrade tests |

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
