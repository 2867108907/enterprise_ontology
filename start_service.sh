#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SERVICE_DIR="$PROJECT_DIR/service"
PID_FILE="$PROJECT_DIR/logs/service.pid"
LOG_FILE="$PROJECT_DIR/logs/service.log"

mkdir -p "$PROJECT_DIR/logs"

if [[ -f "$PROJECT_DIR/.env" ]]; then
  set -a
  # shellcheck disable=SC1091
  source "$PROJECT_DIR/.env"
  set +a
fi

export PLATFORM_PROJECT_ROOT="${PLATFORM_PROJECT_ROOT:-$PROJECT_DIR}"

if command -v screen >/dev/null 2>&1; then
  screen -S ontology-service -X quit >/dev/null 2>&1 || true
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

cd "$SERVICE_DIR"
if command -v screen >/dev/null 2>&1; then
  : > "$LOG_FILE"
  screen -dmS ontology-service bash -lc "cd '$SERVICE_DIR' && exec java -jar target/semantic-search-service-0.1.0.jar >> '$LOG_FILE' 2>&1"
  for _ in {1..30}; do
    new_pid="$(lsof -tiTCP:8080 -sTCP:LISTEN 2>/dev/null | head -1 || true)"
    if [[ -n "$new_pid" ]]; then
      printf '%s' "$new_pid" > "$PID_FILE"
      echo "semantic-search-service started: pid=$new_pid"
      echo "log: $LOG_FILE"
      exit 0
    fi
    sleep 1
  done
  echo "semantic-search-service failed to start. Recent log:"
  tail -120 "$LOG_FILE"
  exit 1
else
  nohup java -jar target/semantic-search-service-0.1.0.jar > "$LOG_FILE" 2>&1 &
  new_pid="$!"
  printf '%s' "$new_pid" > "$PID_FILE"
fi

echo "semantic-search-service started: pid=$new_pid"
echo "log: $LOG_FILE"
