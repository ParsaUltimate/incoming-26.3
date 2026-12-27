#!/usr/bin/env bash
# Always work in a fresh temporary directory. Never select a user's game directory.
set -euo pipefail
cd "$(dirname "$0")/.."
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
mkdir -p "$scratch/fabric/run" "$scratch/mod/src"
cp -R src gradle gradlew gradle.properties settings.gradle build.gradle smoke "$scratch/fabric/"
cp -R ../mod/src/{main,test} "$scratch/mod/src/"
cp ../{LICENSE,SOUND-CREDITS.md} "$scratch/"
cd "$scratch/fabric"
cp smoke/ClientSmoke.java src/client/java/ua/zentix/incoming/client/
cp smoke/ServerSmoke.java src/main/java/ua/zentix/incoming/
python3 - <<'PY'
import json, pathlib
path = pathlib.Path('src/main/resources/fabric.mod.json')
mod = json.loads(path.read_text())
mod['entrypoints']['client'].append('ua.zentix.incoming.client.ClientSmoke')
mod['entrypoints']['server'] = ['ua.zentix.incoming.ServerSmoke']
path.write_text(json.dumps(mod))
PY
touch run/incoming-smoke-only
if [[ ${INCOMING_TEST_EULA:-} == accepted ]]; then
    echo 'eula=true' >run/eula.txt
    printf 'server-ip=127.0.0.1\nserver-port=0\nview-distance=3\nsimulation-distance=3\n' >run/server.properties
    timeout 7m ./gradlew runServer --console=plain | tee first.log
    grep -F INCOMING_SMOKE_PLACED first.log
    touch run/verify-reload
    timeout 5m ./gradlew runServer --console=plain | tee second.log
    grep -F INCOMING_SMOKE_RELOADED second.log
else
    echo "Server skipped. Set INCOMING_TEST_EULA=accepted only if you agree to https://aka.ms/MinecraftEULA."
fi
echo 'onboardAccessibility:false' >run/options.txt
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe ALSOFT_DRIVERS=null SDL_AUDIO_DRIVER=dummy SDL_VIDEO_DRIVER=x11
timeout --kill-after=10s 4m xvfb-run -a -s '-screen 0 1280x720x24 +extension GLX +render -noreset' \
    bash -ec 'glxinfo -B && exec ./gradlew runClient --console=plain' | tee client.log
grep -F INCOMING_SMOKE_TITLE client.log
grep -F INCOMING_SMOKE_EDITOR client.log
