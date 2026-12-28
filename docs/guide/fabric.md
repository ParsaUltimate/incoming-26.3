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

Select Shahed, Lancet, cruise missile or B-2 in the editor and carry one matching munition per shot. Lancet circles for 25 seconds by default. The B-2 releases a penetrating bomb. Press **N** to follow your nearest tracked projectile and again to return. Flights leaving active terrain can disappear without refund. Long-range simulation remains unavailable.

**Nuclear strikes are disabled by default.** In a disposable world, an operator can set `/gamerule incoming:nuclear_enabled true`. Choose ICBM or fit a nuclear warhead to the cruise missile or B-2. The latter two require an extra warhead in survival. Set the yield and burst mode where available. Fire twice at the same point, with 3 to 10 seconds between clicks. By default only operators can confirm. Turn the rule off after testing. A ground burst can leave a crater and a short-lived hazard. Hold the Geiger counter nearby to hear clicks. The cloud lasts up to two minutes and the flash respects the lightning flash accessibility option. Set `/gamerule incoming:block_damage false` before firing to limit terrain damage. Entities may still be harmed.

For building and the full checklist see [Fabric migration](../FABRIC.md).

## World settings

Operators can adjust the designator limits with `/gamerule`. For example, `/gamerule incoming:max_salvo 7` limits a conventional salvo to seven rounds. The defaults are `incoming:max_salvo 30`, `incoming:max_spread 150`, `incoming:max_yield 100` and `incoming:carrier_nukes true`. These settings affect stored selections. They grant no launch permission. The test build does not import NeoForge configuration files.

## Second key

Only on an isolated server where non-operator testing is intended, enable `incoming:designator_for_everyone` and `incoming:nuclear_enabled`, then set `incoming:nuke_ops_only` to false. A non-operator must review the target twice as above. With other players online, a different living player within 16 blocks must press **period** within 30 seconds. Keep the original designator and settings in hand until confirmation. Changing them cancels the pending order. The server checks payment at confirmation. A sole online player skips the second key. Non-operator orders include at least 90 seconds of warning before the scheduled hit. The two key settings are `incoming:second_key_distance` and `incoming:second_key_window`.

## Targeting map

With the designator in your main hand, press **comma** to open a north-up map of loaded terrain. Scroll to change the sampling interval between 1 and 8 blocks. Click a colored cell and check its coordinates. Press **Enter** or **FIRE** to send the order. The server checks the current surface, distance, active chunks, permissions and ammunition. Map strikes can reach over obstacles within 400 blocks. Linked launchers receive a mission instead. For nuclear confirmation, reopen the map and select the same column.

## Ground systems

* Place your SAM, leave the top clear and right-click with interceptors. It scans every ten ticks with a clear line of sight. The maximum range is 128 blocks, reduced for smaller radar signatures. It ignores the owner and online teammates. It does not engage Grad rockets, ICBMs or released bombs. Use an empty hand to check status. Two storage slots feed four rails, one round every eight seconds by default. Operators can tune `incoming:sam_rails` and `incoming:sam_reload_seconds`.
* Right-click your fixed launcher with ammunition to load one item per click. It holds nine stacks with one Grad pack per slot. Hoppers can insert compatible ammunition into either device. They cannot extract it. Right-click with the designator to link or unlink. A scoped shot with links assigns a mission to nearby loaded launchers. Pulse redstone to launch. The owner must be online in the same dimension and still have launch permission. Only conventional drones, Lancets, cruise missiles and Grad rockets are supported. Sneak and use the designator in the air to open settings and clear all links.
* Place a substation beside a powered redstone lamp. A nearby impact can darken the local district if the station survives. The scan extends 16 blocks horizontally and six vertically. Power returns after 1,200 ticks by default (`incoming:outage_ticks`) plus scan time. If the station breaks or the lamp unloads, toggle the lamp's power to refresh it.

## Commands and fire

Use `/incoming help` and `/incoming clear`. Players can recall their own loaded conventional aircraft and missiles. Operators can clear all loaded flights and active bursts. Clearing never repairs terrain. Operators can use `/incoming give`, `/incoming drone at 8 201 24` or `/incoming salvo grad 3 0 look`. Conventional command launches bypass ammunition costs and use the same active-area checks. Nuclear strikes require the designator. The `incoming:blast_fires` game rule enables vanilla explosion ignition when block damage is enabled. It defaults to false. A held counter reports the local simulated fallout rate for a nearby active ground burst.
