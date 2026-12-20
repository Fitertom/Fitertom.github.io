#!/usr/bin/env bash
# Run one deterministic simulation on a fresh Forge 1.7.10 server.
#
#   run-harness.sh <run-name> [extra-mods-dir] [-- extra JVM -D options]
#
# Env:
#   MCENV        dir with jdk8 + installed Forge server   (default /home/user/mcenv)
#   TICKS        ticks to simulate                        (default 600)
#   EVERY        checkpoint interval                      (default 20)
#   SEED         world seed                               (default 12345)
#   VIEW         view-distance                            (default 6)
#   DUMP_TICKS   ticks to write full text dumps for       (default "")
#   BOT_PATH     still | line                             (default line)
set -euo pipefail
NAME=${1:?run name}; shift
EXTRA_MODS=""
if [[ $# -gt 0 && $1 != "--" ]]; then EXTRA_MODS=$1; shift; fi
[[ ${1:-} == "--" ]] && shift

MCENV=${MCENV:-/home/user/mcenv}
HERE=$(cd "$(dirname "$0")" && pwd)
HARNESS_JAR=$(ls "$HERE"/../harness/build/libs/mcopt-harness-*.jar | grep -v -- '-dev.jar' | head -1)
JAVA8=$(ls -d "$MCENV"/jdk8*/bin/java | head -1)
RUN="$MCENV/runs/$NAME"

rm -rf "$RUN"; mkdir -p "$RUN/server/mods"
cd "$RUN/server"
for f in "$MCENV"/server/*.jar "$MCENV"/server/libraries; do ln -s "$f" .; done
cp "$HARNESS_JAR" mods/
[[ -n $EXTRA_MODS ]] && cp "$EXTRA_MODS"/*.jar mods/
echo "eula=true" > eula.txt
PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
cat > server.properties <<P
level-seed=${SEED:-12345}
level-name=world
server-ip=127.0.0.1
server-port=$PORT
online-mode=false
view-distance=${VIEW:-6}
spawn-npcs=true
spawn-animals=true
spawn-monsters=true
difficulty=2
snooper-enabled=false
P

set +e
timeout ${TIMEOUT:-1800} "$JAVA8" -Xms2G -Xmx2G -XX:+UseSerialGC \
  -Dharness.ticks=${TICKS:-600} -Dharness.every=${EVERY:-20} -Dharness.denseFrom=${DENSE_FROM:-2147483647} \
  -Dharness.out="$RUN/out" -Dharness.dumpTicks="${DUMP_TICKS:-}" \
  -Dharness.botPath=${BOT_PATH:-line} "$@" \
  -jar forge-1.7.10-10.13.4.1614-1.7.10-universal.jar nogui < /dev/null > "$RUN/server.log" 2>&1
code=$?
set -e
if [[ ! -f $RUN/out/done.txt ]]; then
  echo "run $NAME FAILED (exit $code), see $RUN/server.log" >&2
  tail -40 "$RUN/server.log" >&2
  exit 1
fi
echo "run $NAME ok: $(tr '\n' ' ' < "$RUN/out/done.txt")"
