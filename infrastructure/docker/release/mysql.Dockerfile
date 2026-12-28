# syntax=docker/dockerfile:1
FROM golang:1.27.5-alpine@sha256:8a75a689dd0c842764e6df05ff6d8a06fd2c2824f3668352f747bef28e6b39fa AS helper
RUN CGO_ENABLED=0 go install -trimpath github.com/tianon/gosu@v0.0.0-20261025094355-29b939aa5bd4

FROM mysql:26.10@sha256:b2d806b60b499a55279a781a292f057263190c4a769e81cd18af013b31ebee92
# The optional mysqlsh administration shell bundles a separate Python runtime.
# HealthBridge uses mysqld, the mysql CLI, JDBC and standard logical backups.
RUN rpm -e mysql-shell \
    && microdnf -y --disablerepo='*' --enablerepo=ol9_baseos_latest update glibc glibc-common glibc-minimal-langpack libxml2 \
    && microdnf clean all
COPY --from=helper /go/bin/gosu /usr/local/bin/gosu
RUN gosu mysql true && mysqld --version && mysql --version && mysqldump --version
