# Testing Incoming on Fabric 26.3

[Русский](ru/fabric.md)

Only the Grad has an experimental launch path. Defenses and aftermath remain unavailable. The original guide describes the full NeoForge edition. Never open an existing world with this build. Missing blocks, entities or data can be lost on save.

1. Make a separate Minecraft Java Edition 26.3 instance with Java 25 and Fabric Loader 0.20.1.
2. Add Fabric API 0.170.0+26.3 and the development JAR built from this branch to its empty `mods` folder. Leave out the NeoForge JAR and optional integrations. Use the same build on both sides for server experiments.
3. Start a new creative world. Look for the Incoming tab. To check the recipe in survival, place redstone above a spyglass, a compass below it and an iron ingot on each side.
4. Hold the Strike Designator in first person. Hold right-click for the scope and use the wheel to cycle weapons. The rangefinder uses loaded blocks and entities. It cannot locate distant terrain or moving contraptions outside that view.
5. Sneak and right-click to edit weapon, count and spread. Choose **Done** to send settings to the server. **Cancel** or Escape discards edits. Check the item tooltip after switching slots and after rejoining.

6. As an operator, choose Grad, count 1 and spread 0. Stand outside with open sky, hold right-click, aim at a nearby block and tap left-click. The server checks your line of sight up to 400 blocks. Stay within simulation distance. Try a larger salvo after the first shot.
7. In survival, carry Grad Rocket Packs. A pack contains 40 rounds. Each accepted order spends all its rounds immediately. The tooltip shows the remainder. Creative players need no ammunition. The cooldown covers the launch sequence.

Only operators can launch by default. Use `/gamerule incoming:designator_for_everyone true` in an isolated test world to let non-operators launch too. Reset it to `false` afterwards. **The explosion can damage blocks and players.** Do not use on a public server. Claim protection and friendly-fire rules have not been validated.

The temporary launch point is above the player. The flight uses the mod's wind and drag model, with a small vanilla explosion on block or water contact. A round that leaves the active area can disappear without a refund. There is no launch rack, staged damage, smoke or projectile camera. The Geiger counter has no live radiation reading. The map, projectile camera and nuclear controls are unavailable.

For building and the full checklist see [Fabric migration](../FABRIC.md).

## World settings

Operators can adjust the designator limits with `/gamerule`. For example, `/gamerule incoming:max_salvo 7` limits a conventional salvo to seven rounds. The defaults are `incoming:max_salvo 30`, `incoming:max_spread 150`, `incoming:max_yield 100` and `incoming:carrier_nukes true`. These settings affect stored selections. They grant no launch permission. The test build does not import NeoForge configuration files.
