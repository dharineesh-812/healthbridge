# syntax=docker/dockerfile:1
FROM golang:1.27.5-alpine@sha256:8a75a689dd0c842764e6df05ff6d8a06fd2c2824f3668352f747bef28e6b39fa AS build
WORKDIR /build
ENV CGO_ENABLED=0 GOFLAGS=-p=4
RUN --mount=type=cache,target=/go/pkg/mod --mount=type=cache,target=/root/.cache/go-build \
    go mod init healthbridge.local/caddy-build \
    && go get github.com/caddyserver/caddy/v2/cmd/caddy@v2.11.9 \
        golang.org/x/net@v0.65.0 github.com/klauspost/compress@v1.20.2 \
        github.com/smallstep/certificates@v0.31.0 go.step.sm/crypto@v0.96.1 github.com/go-jose/go-jose/v4@v4.1.9 \
    && go build -trimpath -o /usr/local/bin/caddy github.com/caddyserver/caddy/v2/cmd/caddy

FROM caddy:2-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0
RUN apk upgrade --no-cache
COPY --from=build /usr/local/bin/caddy /usr/bin/caddy
RUN caddy version
