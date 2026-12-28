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

Select Shahed, Lancet, cruise missile or B-2 in the editor and carry one matching munition per shot. Lancet circles for 25 seconds by default. The B-2 releases a penetrating bomb. Press **N** to follow your nearest tracked projectile and again to return. Flights leaving active terrain can disappear without refund. The map and long-range simulation remain unavailable.

**Nuclear strikes are disabled by default.** In a disposable world, an operator can set `/gamerule incoming:nuclear_enabled true`. Choose ICBM or fit a nuclear warhead to the cruise missile or B-2. The latter two require an extra warhead in survival. Set the yield and burst mode where available. Fire twice at the same point, with 3 to 10 seconds between clicks. Only operators can confirm. This test uses one operator. Turn the rule off after testing. A ground burst can leave a crater and a short-lived hazard. Hold the Geiger counter nearby to hear clicks. The cloud lasts up to two minutes and the flash respects the lightning flash accessibility option. Set `/gamerule incoming:block_damage false` before firing to limit terrain damage. Entities may still be harmed.

For building and the full checklist see [Fabric migration](../FABRIC.md).

## World settings

Operators can adjust the designator limits with `/gamerule`. For example, `/gamerule incoming:max_salvo 7` limits a conventional salvo to seven rounds. The defaults are `incoming:max_salvo 30`, `incoming:max_spread 150`, `incoming:max_yield 100` and `incoming:carrier_nukes true`. These settings affect stored selections. They grant no launch permission. The test build does not import NeoForge configuration files.
