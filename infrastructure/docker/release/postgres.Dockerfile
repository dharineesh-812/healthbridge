# syntax=docker/dockerfile:1
FROM golang:1.27.5-alpine@sha256:8a75a689dd0c842764e6df05ff6d8a06fd2c2824f3668352f747bef28e6b39fa AS helper
RUN CGO_ENABLED=0 go install -trimpath github.com/tianon/gosu@v0.0.0-20261025094355-29b939aa5bd4

FROM postgres:17-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325
RUN apk upgrade --no-cache
COPY --from=helper /go/bin/gosu /usr/local/bin/gosu
RUN gosu nobody true
