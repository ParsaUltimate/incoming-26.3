"""Verify the development artifact without launching Minecraft."""
import json
import sys
from zipfile import ZipFile

if len(sys.argv) != 2:
    sys.exit("Pass exactly one Fabric JAR. Run a clean build if older versions are still present.")

with ZipFile(sys.argv[1]) as jar:
    names = set(jar.namelist())
    metadata = json.loads(jar.read('fabric.mod.json'))
    assert metadata['id'] == 'incoming' and metadata['license'] == 'GPL-3.0-only'
    assert metadata['depends']['minecraft'] == '=26.3'
    assert '$' not in metadata['version']
    for mixin in metadata['mixins']:
        assert mixin['environment'] in ('client', '*')
        config = json.loads(jar.read(mixin['config']))
        for cls in config['client' if mixin['environment']=='client' else 'mixins']:
            assert (config['package'] + '.' + cls).replace('.', '/') + '.class' in names, cls
    for side in ['main', 'client']:
        for entry in metadata['entrypoints'][side]:
            assert entry.replace('.', '/') + '.class' in names, entry
    for path in ['LICENSE', 'SOUND-CREDITS.md', 'META-INF/ASSET-NOTICES.txt',
                 'META-INF/LICENSE-FastNoiseLite.txt', 'incoming.png',
                 'assets/incoming/lang/en_us.json', 'assets/incoming/lang/ru_ru.json']:
        assert jar.read(path), path
    for path in names:
        assert not path.endswith(('neoforge.mods.toml', 'accesstransformer.cfg', 'incoming.mixins.json')), path
        if path.endswith('.class'):
            data = jar.read(path)
            assert b'net/neoforged/' not in data, path
            if '/incoming/client/' not in path:
                assert b'net/minecraft/client/' not in data and b'net/fabricmc/fabric/api/client/' not in data, path
        if path.endswith('.json') and path.startswith('data/'):
            assert b'neoforge:' not in jar.read(path), path
    for kind in ('rocket', 'drone', 'loiter', 'missile', 'bomber', 'bomb', 'icbm', 'interceptor'):
        assert jar.read(f'assets/incoming/textures/block/weapon/{kind}.png').startswith(b'\x89PNG')
        mesh = kind + '_body'
        if kind != "interceptor": assert jar.read(f"assets/incoming/models/weapon/{mesh}_lod1.obj")
        assert b'\nf ' in jar.read(f'assets/incoming/models/weapon/{mesh}.obj')
    assert jar.read('assets/incoming/textures/block/weapon/rocket.png').startswith(b'\x89PNG')
    # Smoke is a production plume material. Reject all test entrypoints and nested helpers.
    probes = {'ClientSmoke', 'ServerSmoke', 'SalvoProbe', 'WeaponsProbe', 'ExposureProbe', 'RangeProbe', 'PairProbe'}
    for path in names:
        if path.endswith('.class'):
            assert path.rsplit('/', 1)[-1].split('$')[0].removesuffix('.class') not in probes, path
    assert 'ua/zentix/incoming/client/fx/plume/Smoke.class' in names
    assert len([n for n in names if n.startswith('assets/incoming/blockstates/unlit_') and n.endswith('.json')]) == 19
    for name in ['nuke_fragile', 'nuke_ground', 'nuke_masonry', 'nuke_plants', 'pulse_grass', 'pulse_dry', 'pulse_fabric']:
        values = json.loads(jar.read(f'data/incoming/tags/block/{name}.json'))['values']
        assert values and '#minecraft:tall_flowers' not in values
    assert jar.read('assets/incoming/models/weapon/sam_pack.obj')
    assert jar.read('assets/incoming/textures/block/weapon/sam.png')
    for effect in ['fire', 'fireball', 'spark', 'flash', 'smoke', 'ring']:
        definition = json.loads(jar.read(f'assets/incoming/particles/{effect}.json'))
        for sprite in definition['textures']:
            assert jar.read('assets/incoming/textures/particle/' + sprite.split(':')[1] + '.png').startswith(b'\x89PNG')
    for stage in ("vsh", "fsh"):
        assert jar.read("assets/incoming/shaders/core/plume." + stage).startswith(b"#version 330")
    assert jar.read('assets/incoming/shaders/core/fuel_smoke.fsh').startswith(b'#version 330')
    for name in ('burns', 'radiation_sickness'):
        assert jar.read(f'assets/incoming/textures/mob_effect/{name}.png').startswith(b'\x89PNG')
    sounds = json.loads(jar.read('assets/incoming/sounds.json'))
    for event in sounds.values():
        for entry in event['sounds']:
            sound = entry if isinstance(entry, str) else entry['name']
            if sound.startswith('incoming:'):
                path = 'assets/incoming/sounds/' + sound.split(':')[1] + '.ogg'
                assert jar.read(path).startswith(b'OggS'), path
    for name in ['strike_designator', 'shahed', 'lancet', 'cruise_missile', 'grad_rockets', 'icbm',
                 'bunker_buster', 'nuclear_warhead', 'interceptor', 'geiger_counter', 'trinitite', 'sam', 'substation', 'fixed_launcher']:
        assert f'assets/incoming/items/{name}.json' in names, name
        assert f'assets/incoming/models/item/{name}.json' in names, name
    for name in ['trinitite', 'sam', 'substation', 'fixed_launcher']:
        assert f'assets/incoming/blockstates/{name}.json' in names, name
        assert f'data/incoming/loot_table/blocks/{name}.json' in names, name
    print(f"Incoming {metadata['version']}, {len(sounds)} sound events, archive checks passed")
