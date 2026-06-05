#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SERVICE_DIR="$PROJECT_DIR/service"
PID_FILE="$PROJECT_DIR/logs/service.pid"
LOG_FILE="$PROJECT_DIR/logs/service.log"
PORT=8080
LOCAL_MAVEN="$PROJECT_DIR/tools/apache-maven-3.9.9/bin/mvn"

mkdir -p "$PROJECT_DIR/logs"

if [[ -f "$PROJECT_DIR/.env" ]]; then
  set -a
  # shellcheck disable=SC1091
  source "$PROJECT_DIR/.env"
  set +a
fi

export PLATFORM_PROJECT_ROOT="${PLATFORM_PROJECT_ROOT:-$PROJECT_DIR}"

if [[ "${SKIP_CONSOLE_BUILD:-0}" != "1" ]]; then
  echo "building console static assets..."
  npm --prefix "$PROJECT_DIR/console" run build
fi

if [[ "${SKIP_SERVICE_BUILD:-0}" != "1" ]]; then
  if [[ -n "${MAVEN_CMD:-}" ]]; then
    maven_cmd="$MAVEN_CMD"
  elif [[ -x "$LOCAL_MAVEN" ]]; then
    maven_cmd="$LOCAL_MAVEN"
  elif command -v mvn >/dev/null 2>&1; then
    maven_cmd="mvn"
  else
    echo "Maven not found. Install Maven, set MAVEN_CMD, or keep tools/apache-maven-3.9.9 available."
    exit 1
  fi
  echo "building service jar..."
  "$maven_cmd" -f "$SERVICE_DIR/pom.xml" -q -DskipTests package
fi

if [[ -f "$PID_FILE" ]]; then
  old_pid="$(cat "$PID_FILE")"
  if [[ -n "$old_pid" ]] && kill -0 "$old_pid" 2>/dev/null; then
    kill "$old_pid"
    for _ in {1..15}; do
      if ! kill -0 "$old_pid" 2>/dev/null; then
        break
      fi
      sleep 1
    done
    if kill -0 "$old_pid" 2>/dev/null; then
      kill -9 "$old_pid"
    fi
  fi
fi

port_pid="$(lsof -tiTCP:$PORT -sTCP:LISTEN 2>/dev/null | head -1 || true)"
if [[ -n "$port_pid" ]]; then
  echo "port $PORT is already in use by pid=$port_pid"
  echo "stop or reuse the existing service; this project does not fall back to another port by default."
  exit 1
fi

cd "$SERVICE_DIR"
: > "$LOG_FILE"
new_pid="$(
  SERVICE_DIR="$SERVICE_DIR" LOG_FILE="$LOG_FILE" PORT="$PORT" python3 - <<'PY'
import os
import subprocess

service_dir = os.environ["SERVICE_DIR"]
log_file = os.environ["LOG_FILE"]
port = os.environ["PORT"]
log = open(log_file, "ab", buffering=0)
process = subprocess.Popen(
    ["java", "-jar", "target/semantic-search-service-0.1.0.jar", f"--server.port={port}"],
    cwd=service_dir,
    stdin=subprocess.DEVNULL,
    stdout=log,
    stderr=subprocess.STDOUT,
    start_new_session=True,
)
print(process.pid)
PY
)"

for _ in {1..30}; do
  port_pid="$(lsof -tiTCP:$PORT -sTCP:LISTEN 2>/dev/null | head -1 || true)"
  if [[ "$port_pid" == "$new_pid" ]]; then
    printf '%s' "$new_pid" > "$PID_FILE"
    echo "semantic-search-service started: pid=$new_pid"
    echo "url: http://localhost:$PORT"
    echo "log: $LOG_FILE"
    exit 0
  fi
  if ! kill -0 "$new_pid" 2>/dev/null; then
    break
  fi
  sleep 1
done

echo "semantic-search-service failed to start on port $PORT. Recent log:"
tail -120 "$LOG_FILE"
exit 1
