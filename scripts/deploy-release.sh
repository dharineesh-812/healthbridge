#!/usr/bin/env bash
set -euo pipefail

sha=$1
registry=$2
[[ "$sha" =~ ^[0-9a-f]{40}$ && "$registry" =~ ^ghcr\.io/[a-z0-9_.-]+/[a-z0-9_.-]+$ ]]
root="$HOME/healthbridge"
release="$root/releases/$sha"
env_file="$root/.env.release"
test -r "$env_file"
mkdir -p "$release"
tar -xzf "$HOME/healthbridge-$sha.tar.gz" -C "$release"
export HEALTHBRIDGE_BACKEND_IMAGE="$registry/backend:$sha"
export HEALTHBRIDGE_FRONTEND_IMAGE="$registry/frontend:$sha"
export HEALTHBRIDGE_MINIO_IMAGE="$registry/minio:$sha"
export HEALTHBRIDGE_POSTGRES_IMAGE="$registry/postgres:$sha"
export HEALTHBRIDGE_REDIS_IMAGE="$registry/redis:$sha"
export HEALTHBRIDGE_RABBITMQ_IMAGE="$registry/rabbitmq:$sha"
export HEALTHBRIDGE_TLS_IMAGE="$registry/tls:$sha"
export HEALTHBRIDGE_RELEASE_PROFILES=production,portfolio
compose=(docker compose -p healthbridge-release -f "$release/compose.release.yaml" --env-file "$env_file" --profile tls)
"${compose[@]}" config --quiet
if docker volume inspect healthbridge-release_postgres-data >/dev/null 2>&1 ||
   docker volume inspect healthbridge-release_minio-data >/dev/null 2>&1; then
  if [[ ! -f "$root/.stage8-storage-migration-verified" ]] ||
     ! docker volume inspect healthbridge-release_postgres-alpine-data >/dev/null 2>&1 ||
     ! docker volume inspect healthbridge-release_silo-data >/dev/null 2>&1; then
    echo 'Existing release volumes require the verified Stage 8 data migration in OPERATIONS_RUNBOOK.md.' >&2
    exit 1
  fi
fi
"${compose[@]}" pull
"${compose[@]}" up -d --no-build --wait --wait-timeout 240
printf '%s\n' "$sha" > "$root/current-release"
