"""Rebuild item definitions and vanilla recipes from the shared resource pack."""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SOURCE = ROOT.parent / 'mod/src/main/resources'
OUTPUT = ROOT / 'src/main/resources'


def generate():
    for name, count in [('smoke', 16), ('fire', 8), ('fireball', 48), ('flash', 1), ('spark', 1), ('ring', 1)]:
        frames = [name] if count == 1 else [f'{name}_{i:02d}' for i in range(count)]
        for frame in frames:
            assert (SOURCE / f'assets/incoming/textures/fx/particle/{frame}.png').is_file()
        yield f'assets/incoming/particles/{name}.json', {'textures': ['incoming:' + frame for frame in frames]}
    for model in sorted((SOURCE / 'assets/incoming/models/item').glob('*.json')):
        yield 'assets/incoming/items/' + model.name, {
            'model': {'type': 'minecraft:model', 'model': 'incoming:item/' + model.stem}
        }
    for path in sorted((SOURCE / 'data/incoming/recipe').glob('*.json')):
        recipe = json.loads(path.read_text(encoding='utf8'))
        conditions = recipe.pop('neoforge:conditions', [])
        if conditions:
            if conditions == [{'type': 'neoforge:mod_loaded', 'modid': 'create'}]:
                continue
            if conditions != [{'type': 'neoforge:not', 'value': {'type': 'neoforge:mod_loaded', 'modid': 'create'}}]:
                raise ValueError(f'Unexpected recipe conditions in {path}')
        # Preserve the fallback recipe ID so the unlock criteria and rewards agree.
        for key, ingredient in recipe['key'].items():
            if set(ingredient) != {'item'}:
                raise ValueError(f'Expected item in {path}: {ingredient}')
            recipe['key'][key] = ingredient['item']
        yield path.relative_to(SOURCE).as_posix(), recipe
        unlock = SOURCE / 'data/incoming/advancement/recipes' / recipe['category'] / path.name
        advancement = json.loads(unlock.read_text(encoding='utf8'))
        if advancement.pop('neoforge:conditions', []) != conditions:
            raise ValueError(f'Inconsistent conditions in {unlock}')
        unlocked = advancement["criteria"]["has_the_recipe"]["conditions"]
        unlocked["recipes"] = unlocked.pop("recipe")
        yield unlock.relative_to(SOURCE).as_posix(), advancement
    yield 'data/minecraft/tags/block/mineable/pickaxe.json', {'values': ['incoming:trinitite', 'incoming:sam', 'incoming:fixed_launcher', 'incoming:substation']}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    expected = set()
    for name, obj in generate():
        path = OUTPUT / name
        expected.add(path)
        if args.check:
            if json.loads(path.read_text(encoding='utf8')) != obj:
                raise SystemExit(f'Stale file: {path}')
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(json.dumps(obj, indent=2) + '\n', encoding='utf8')
    if args.check:
        for folder in ['assets/incoming/items', 'data/incoming/recipe', 'data/incoming/advancement/recipes']:
            extra = set((OUTPUT / folder).rglob('*.json')) - expected
            if extra:
                raise SystemExit(f'Unexpected resources: {extra}')
    print(f'{len(expected)} generated resources')
