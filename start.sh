#!/bin/bash
set -eu
cd "$(dirname "$0")"
if [ ! -e .env ] && [ -z "${FLUPPY_DB_PASSWORD:-}" ]; then
  if docker volume inspect fluppy-local_data >/dev/null 2>&1; then
    echo "Для существующей базы восстановите FLUPPY_DB_PASSWORD в .env" >&2
    exit 1
  fi
  password=$(openssl rand -hex 32)
  (umask 077; set -C; printf 'FLUPPY_DB_PASSWORD=%s\n' "$password" > .env)
  unset password
fi
bash scripts/prepare-keys.sh
docker compose up -d --build --wait --wait-timeout 180
if [ "$(uname -s)" = Darwin ]; then open https://127.0.0.1:8443/; fi
