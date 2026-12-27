# Testing Incoming on Fabric 26.3

[Русский](ru/fabric.md)

This experimental build has no strike launches, defenses or aftermath. The original guide describes the full NeoForge edition. Never open an existing world with this build. Missing blocks, entities or data can be lost on save.

1. Make a separate Minecraft Java Edition 26.3 instance with Java 25 and Fabric Loader 0.20.1.
2. Add Fabric API 0.170.0+26.3 and the development JAR built from this branch to its empty `mods` folder. Leave out the NeoForge JAR and optional integrations. Use the same build on both sides for server experiments.
3. Start a new creative world. Look for the Incoming tab. To check the recipe in survival, place redstone above a spyglass, a compass below it and an iron ingot on each side.
4. Hold the Strike Designator in first person. Hold right-click for the scope and use the wheel to cycle weapons. The rangefinder uses loaded blocks and entities. It cannot locate distant terrain or moving contraptions outside that view.
5. Sneak and right-click to edit weapon, count and spread. Choose **Done** to send settings to the server. **Cancel** or Escape discards edits. Check the item tooltip after switching slots and after rejoining.

The ammunition is for recipe and inventory tests. The Geiger counter has no live radiation reading. Left-click does not fire. The map, projectile camera and nuclear controls are unavailable.

For building and the full checklist see [Fabric migration](../FABRIC.md).

## World settings

Operators can adjust the designator limits with `/gamerule`. For example, `/gamerule incoming:max_salvo 7` limits a conventional salvo to seven rounds. The defaults are `incoming:max_salvo 30`, `incoming:max_spread 150`, `incoming:max_yield 100` and `incoming:carrier_nukes true`. These settings affect stored selections. They grant no launch permission. The test build does not import NeoForge configuration files.
