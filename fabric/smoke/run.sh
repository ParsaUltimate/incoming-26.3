#!/usr/bin/env bash
# Always work in a fresh temporary directory. Never select a user's game directory.
set -euo pipefail
cd "$(dirname "$0")/.."
scratch=$(mktemp -d)
cleanup() {
    if [[ -f "$scratch/fabric/second.log" ]]; then tail -100 "$scratch/fabric/second.log"; fi
    if [[ -f "$scratch/client/peer.log" ]]; then tail -50 "$scratch/client/peer.log"; fi
    if [[ -n ${peer_pid:-} ]]; then
        kill "$peer_pid" 2>/dev/null || true
        wait "$peer_pid" || true
    fi
    if [[ -n ${server_pid:-} ]]; then
        kill "$server_pid" 2>/dev/null || true
        wait "$server_pid" || true
    fi
    rm -rf -- "$scratch"
}
trap cleanup EXIT
mkdir -p "$scratch/fabric/run" "$scratch/mod/src"
cp -R src gradle gradlew gradle.properties settings.gradle build.gradle smoke "$scratch/fabric/"
cp -R ../mod/src/{main,test} "$scratch/mod/src/"
cp ../{LICENSE,SOUND-CREDITS.md} "$scratch/"
cd "$scratch/fabric"
cp smoke/ClientSmoke.java src/client/java/ua/zentix/incoming/client/
# Instrument only the disposable copy. The shipping renderer holds no test state.
sed -i '/private static RenderType volume;/a\    static volatile boolean submitted;' src/client/java/ua/zentix/incoming/client/PlumeVolume.java
sed -i '/nodes.submitCustomGeometry(pose, volume, (matrix, buffer) -> {/a\            submitted = true;' src/client/java/ua/zentix/incoming/client/PlumeVolume.java
cp smoke/{ServerSmoke,SalvoProbe,WeaponsProbe,RangeProbe,ExposureProbe,PairProbe}.java src/main/java/ua/zentix/incoming/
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
    if [[ ${1:-} == --bomber ]]; then
        touch run/bomber-only
        echo 'pause-when-empty-seconds=-1' >>run/server.properties
        timeout 7m ./gradlew runServer --console=plain | tee first.log
        grep -F INCOMING_BOMBER_SAVED first.log
        touch run/verify-reload
        timeout 7m ./gradlew runServer --console=plain | tee second.log
        grep -F INCOMING_BOMBER_DROP second.log
        touch run/verify-hold
        timeout 7m ./gradlew runServer --console=plain | tee held.log
        grep -F INCOMING_BOMBER_IMPACT held.log
        exit 0
    fi
    if [[ ${1:-} == --course ]]; then
        touch run/course-only
        echo 'pause-when-empty-seconds=-1' >>run/server.properties
        timeout 7m ./gradlew runServer --console=plain | tee first.log
        grep -F INCOMING_COURSE_COMPLETE first.log
        exit 0
    fi
    if [[ ${1:-} == --weapons ]]; then
        touch run/weapons-only
        echo 'pause-when-empty-seconds=-1' >>run/server.properties
        timeout 7m ./gradlew runServer --console=plain | tee first.log
        grep -F INCOMING_WEAPONS_SMOTHER first.log
        grep -F INCOMING_WEAPONS_MATERIALS first.log
        grep -F INCOMING_WEAPONS_GRID_COMMANDS first.log
        grep -F INCOMING_WEAPONS_CAMERA first.log
        grep -F INCOMING_WEAPONS_EYES first.log
        grep -F INCOMING_WEAPONS_OBSTRUCTION first.log
        grep -F INCOMING_WEAPONS_APPROACH first.log
        grep -F INCOMING_WEAPONS_FALL first.log
        grep -F INCOMING_WEAPONS_DRILL first.log
        grep -F INCOMING_WEAPONS_BURIED first.log
        grep -F INCOMING_WEAPONS_EXPOSURE first.log
        grep -F INCOMING_WEAPONS_COMPLETE first.log
        exit 0
    fi
    if [[ ${1:-} == --site || ${1:-} == --salvo || ${1:-} == --pressure || ${1:-} == --range ]]; then
        if [[ $1 == --site ]]; then touch run/site-only; elif [[ $1 == --range ]]; then touch run/range-only; elif [[ $1 == --pressure ]]; then touch run/pressure-only; else touch run/salvo-only; fi
        echo 'pause-when-empty-seconds=-1' >>run/server.properties
        timeout 7m ./gradlew runServer --console=plain | tee first.log
        grep -E "INCOMING_PRESSURE_SAVED|INCOMING_SALVO_SAVED|INCOMING_RANGE_PARKED|INCOMING_SITE_QUEUED" first.log
        touch run/verify-reload
        timeout 7m ./gradlew runServer --console=plain | tee second.log
        if [[ $1 == --site ]]; then
            grep -F INCOMING_SITE_RELOADED second.log
            touch run/verify-hold
            timeout 7m ./gradlew runServer --console=plain | tee held.log
            grep -F INCOMING_SITE_HELD held.log
            exit 0
        fi
        if [[ $1 == --range ]]; then
            grep -F INCOMING_RANGE_IMPACT second.log
            grep -F INCOMING_RANGE_GRAD second.log
            grep -F INCOMING_RANGE_ARC second.log
            exit 0
        fi
        if [[ $1 == --pressure ]]; then
            grep -F INCOMING_PRESSURE_SHELTER second.log
            grep -F INCOMING_PRESSURE_RESTORED second.log
            exit 0
        fi
        grep -F INCOMING_SALVO_RESTORED second.log
        grep -F INCOMING_SALVO_CLEARED second.log
        exit 0
    fi
    timeout 7m ./gradlew runServer --console=plain | tee first.log
    grep -F INCOMING_SMOKE_PLACED first.log
    touch run/verify-reload
    # Separate run directories prevent file locks and keep the client away from the test save.
    mkdir -p ../client/run
    cp -R src gradle gradlew gradle.properties settings.gradle build.gradle ../client/
    python3 - <<'PY' >../client/run/test-port
import socket
with socket.socket() as s:
    s.bind(('127.0.0.1', 0))
    print(s.getsockname()[1])
PY
    port=$(cat ../client/run/test-port)
    printf 'server-ip=127.0.0.1\nserver-port=%s\nonline-mode=false\nwhite-list=false\nenforce-secure-profile=false\nview-distance=6\nsimulation-distance=6\npause-when-empty-seconds=-1\n' "$port" >run/server.properties
    touch run/await-client
    if [[ ${1:-} == --pair ]]; then
        # Populate Loom's shared cache before two clients request the same objects.
        for attempt in 1 2 3; do
            if timeout 6m ./gradlew downloadAssets --console=plain; then break; fi
            if [[ $attempt == 3 ]]; then exit 1; fi
            sleep 5
        done
        touch run/pair-only ../client/run/pair-only
        cp -R ../client ../peer
        echo "tasks.named('runClient') { args '--username', 'FirstPilot' }" >>../client/build.gradle
        echo "tasks.named('runClient') { args '--username', 'SecondPilot' }" >>../peer/build.gradle
    fi
    timeout --kill-after=10s 7m ./gradlew runServer --console=plain >second.log 2>&1 &
    server_pid=$!
    for _ in {1..120}; do
        if grep -qF INCOMING_SMOKE_RELOADED second.log; then break; fi
        kill -0 "$server_pid" 2>/dev/null || break
        sleep 1
    done
    cat second.log
    grep -F INCOMING_SMOKE_RELOADED second.log
    cd ../client
else
    if [[ -n ${1:-} ]]; then echo "Salvo test requires EULA acceptance"; exit 1; fi
    echo "Server skipped. Set INCOMING_TEST_EULA=accepted only if you agree to https://aka.ms/MinecraftEULA."
fi
echo 'onboardAccessibility:false' >run/options.txt
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe ALSOFT_DRIVERS=null SDL_AUDIO_DRIVER=dummy SDL_VIDEO_DRIVER=x11
if [[ ${1:-} == --pair ]]; then
    printf 'onboardAccessibility:false\nrenderDistance:3\nsimulationDistance:5\nmaxFps:30\n' >run/options.txt
    cp run/options.txt ../peer/run/
    (cd ../peer && exec timeout --kill-after=10s 5m xvfb-run -a -s '-screen 0 1024x768x24 +extension GLX' ./gradlew runClient --console=plain) >peer.log 2>&1 &
    peer_pid=$!
fi
timeout --kill-after=10s 4m xvfb-run -a -s '-screen 0 1280x720x24 +extension GLX +render -noreset' \
    bash -ec 'glxinfo -B && exec ./gradlew runClient --console=plain' | tee client.log
grep -F INCOMING_SMOKE_TITLE client.log
grep -F INCOMING_SMOKE_EDITOR client.log

if [[ -n ${server_pid:-} ]]; then
    if [[ ${1:-} == --pair ]]; then
        wait "$peer_pid" || { tail -100 peer.log; exit 1; }
        peer_pid=
        wait "$server_pid"
        server_pid=
        grep -F INCOMING_PAIR_PAID ../fabric/second.log
        grep -F INCOMING_PAIR_TRACKED client.log
        grep -F INCOMING_PAIR_TRACKED peer.log
        exit 0
    fi
    grep -F INCOMING_SMOKE_SERVER_CLAMP client.log
    grep -F INCOMING_SMOKE_FLIGHT client.log
    grep -F INCOMING_SMOKE_CLOUD client.log
    grep -F INCOMING_SMOKE_VOLUME client.log
    grep -F INCOMING_SMOKE_MAP client.log
    grep -F INCOMING_SMOKE_CAMERA client.log
    wait "$server_pid"
    server_pid=
    for marker in JOINED DENIED PAID RACK IMPACT REFUND LAUNCHER SURFACE; do
        grep -F "INCOMING_SMOKE_$marker" ../fabric/second.log
    done
fi
