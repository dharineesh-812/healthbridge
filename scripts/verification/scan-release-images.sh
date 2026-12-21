#!/usr/bin/env bash
set -euo pipefail

reports=$1
shift
test "$#" -gt 0
mkdir -p "$reports"
failed=0
for target in "$@"; do
  service=${target%%=*}
  image=${target#*=}
  [[ "$service" =~ ^[a-z][a-z0-9-]*$ && -n "$image" && "$target" == *=* ]]
  report="$reports/$service.json"
  if ! docker run --rm --volume /var/run/docker.sock:/var/run/docker.sock \
    --volume healthbridge-ci-trivy:/root/.cache \
    aquasec/trivy:0.69.3@sha256:bcc376de8d77cfe086a917230e818dc9f8528e3c852f7b1aff648949b6258d1c \
    image --timeout 15m --no-progress --scanners vuln --severity HIGH,CRITICAL --format json "$image" > "$report"; then
    failed=1
    continue
  fi
  jq -e '[.Results[]?.Vulnerabilities[]? | select(.Severity == "CRITICAL" or
    (.Severity == "HIGH" and ((.FixedVersion // "") | length > 0)))] | length == 0' "$report" || failed=1
done
exit "$failed"
