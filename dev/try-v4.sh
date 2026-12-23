#!/usr/bin/env bash
# Tries the v4 preview on localhost: downloads the server, starts it with memory storage,
# then writes, reads and counts a first edge. The server keeps running for you to use.
# Needs curl, and either Java 25 or Docker.
#
#   curl -q -fsSLO https://github.com/em3s/actionbase/releases/download/v4-preview.1/try-v4.sh && bash try-v4.sh
#
#   PORT=18080 bash try-v4.sh         another port, 8080 by default
#   JAR=server.jar bash try-v4.sh     a jar you built (./gradlew :server:bootJar), not the download
set -euo pipefail

release=https://github.com/em3s/actionbase/releases/download/v4-preview.1
port=${PORT:-8080}
url=http://127.0.0.1:$port
dir='' pid='' container='' ok=''

fail() { echo "error: $*" >&2; exit 1; }
step() { echo "[${SECONDS}s] $*"; }

# On failure, shows the end of the server log and leaves nothing behind.
cleanup() {
  if [ -z "$ok" ]; then
    if [ -n "$container" ]; then
      docker logs --tail 20 "$container" >&2 || true
      docker rm -f "$container" >/dev/null || true
    elif [ -n "$pid" ]; then
      tail -n 20 "$dir/server.log" >&2 || true
      kill "$pid" 2>/dev/null || true
      wait "$pid" 2>/dev/null || true
    fi
  fi
  # A running Java server still needs its jar.
  if [ -n "$dir" ] && { [ -z "$ok" ] || [ -n "$container" ]; }; then rm -rf "$dir"; fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM

find_java() {
  local java version
  for java in "${JAVA_HOME:-}/bin/java" "$(command -v java || true)" \
    "$(/usr/libexec/java_home -v 25 2>/dev/null || true)/bin/java"; do
    [ -x "$java" ] || continue
    version=$("$java" -version 2>&1 | sed -n 's/.* version "\([0-9]*\).*/\1/p') || continue
    if [ "${version:-0}" -ge 25 ]; then echo "$java"; return; fi
  done
}

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d ' ' -f 1; }

case "$port" in '' | *[!0-9]*) fail "PORT must be a number" ;; esac
[ "$port" -ge 1 ] && [ "$port" -le 65535 ] || fail "PORT must be between 1 and 65535"
command -v curl >/dev/null || fail "curl is needed"
# Never write to a server that is already there.
if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then fail "port $port is taken. Set another: PORT=18080 bash $0"; fi
java=$(find_java)
[ -n "$java" ] || docker info >/dev/null 2>&1 || fail "needs Java 25, or Docker running"

dir=$(mktemp -d)
jar=$dir/actionbase-v4.jar
if [ -n "${JAR:-}" ]; then
  cp "$JAR" "$jar"
else
  step "Downloading $release/actionbase-v4.jar"
  curl -q -fL --progress-bar -o "$jar" "$release/actionbase-v4.jar"
  curl -q -fsSL -o "$jar.sha256" "$release/actionbase-v4.jar.sha256"
  [ "$(sha256 "$jar")" = "$(cut -d ' ' -f 1 "$jar.sha256")" ] || fail "the checksum does not match"
  step "Checksum matches"
fi

options=(-XX:TieredStopAtLevel=1 -XX:+UseSerialGC -jar)
if [ -n "$java" ]; then
  step "Starting with $java"
  # An empty environment and folder, so that no setting or secret of yours reaches the server.
  (cd "$dir" && exec env -i nohup "$java" "${options[@]}" "$jar" --actionbase.storage.type=memory \
    --server.address=127.0.0.1 --server.port="$port") >"$dir/server.log" 2>&1 </dev/null &
  pid=$!
  stop="kill $pid; rm -rf '$dir'"
  alive() { kill -0 "$pid" 2>/dev/null; }
else
  step "Starting with Docker"
  chmod 644 "$jar"
  container=$(docker create -p "127.0.0.1:$port:8080" --user 65534 eclipse-temurin:25-jre-alpine \
    java "${options[@]}" /server.jar --actionbase.storage.type=memory)
  docker cp "$jar" "$container:/server.jar" >/dev/null
  docker start "$container" >/dev/null
  stop="docker rm -f ${container:0:12}"
  alive() { [ "$(docker container inspect -f '{{.State.Running}}' "$container")" = true ]; }
fi

local_curl() { curl -q -fsS --noproxy '*' -m 10 "$@"; }
deadline=$((SECONDS + 60))
# A different process could take the port while the jar downloads.
# Docker reserves the port on start. With Java, wait for our own server to bind.
until { [ -n "$container" ] || grep -q 'Started ServerKt in ' "$dir/server.log"; } &&
  local_curl "$url/actuator/health" 2>/dev/null | grep -q '"status":"UP"'; do
  alive || fail "the server stopped"
  [ $SECONDS -lt $deadline ] || fail "not ready in 60s"
  sleep 0.2
done
alive || fail "the server stopped"
step "Ready"

# check <text in the response> <path> [body to post]
check() {
  local out
  if [ -n "${3:-}" ]; then
    echo "POST /v4/databases$2"
    out=$(local_curl -H 'Content-Type: application/json' -d "$3" "$url/v4/databases$2") || fail "no response"
  else
    echo "GET /v4/databases$2"
    out=$(local_curl "$url/v4/databases$2") || fail "no response"
  fi
  case "$out" in *"$1"*) echo "  $out" ;; *) fail "expected $1, got $out" ;; esac
}

likes=/try/collections/likes
check '"database":"try"' '' '{"database": "try"}'
check '"collection":"likes"' /try/collections \
  '{"collection": "likes", "schema": {"type": "edge", "source": {"type": "string"}, "target": {"type": "string"}}}'
check '"status":"created"' $likes/edges \
  '{"operations": [{"op": "insert", "edge": {"version": 1, "source": "alice", "target": "phone"}}]}'
check '"source":"alice","target":"phone"' "$likes/edges?source=alice&target=phone"
check '"count":1' "$likes/edges/count?target=phone"

ok=1
step "Done. The server is running at $url"
echo "Data is in memory, and goes away when the server stops."
echo "Stop it: $stop"
