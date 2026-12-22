FROM pgsty/silo:RELEASE.2026-12-16T00-00-00Z@sha256:e4c99e238f95c277084ff4ea3d1767cda5cd53739d1405d86f5bb6cfa5022d8f AS silo

# Retain the upstream static binaries on the patched UBI micro runtime.
FROM registry.access.redhat.com/ubi9/ubi-micro:9.9@sha256:1e9b608b3cc00106edbb51b396c9cc4abd7f390b1bec3dbff769afd14ec12d03

USER root
COPY --from=silo /usr/bin/silo /usr/bin/mcli /usr/bin/curl /usr/bin/
COPY --from=silo /licenses /licenses
# Preserve the entry points used by the existing local storage scripts and tests.
RUN mkdir -p /data \
    && ln -s /usr/bin/silo /usr/local/bin/minio \
    && ln -s /usr/bin/mcli /usr/local/bin/mc
ENV MINIO_ACCESS_KEY_FILE=access_key MINIO_SECRET_KEY_FILE=secret_key \
    MINIO_ROOT_USER_FILE=access_key MINIO_ROOT_PASSWORD_FILE=secret_key \
    MINIO_KMS_SECRET_KEY_FILE=kms_master_key MINIO_CONFIG_ENV_FILE=config.env \
    HOME=/tmp MC_CONFIG_DIR=/tmp/.mc
EXPOSE 9000
VOLUME /data
ENTRYPOINT ["/usr/local/bin/minio"]
