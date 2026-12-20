#!/bin/sh
set -eu
: "${MINIO_ROOT_USER:?Configure a local MinIO root user}"
: "${MINIO_ROOT_PASSWORD:?Configure a local MinIO root password}"
exec /usr/local/bin/minio "$@"
