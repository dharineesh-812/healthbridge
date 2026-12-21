FROM pgsty/silo:RELEASE.2026-12-16T00-00-00Z@sha256:e4c99e238f95c277084ff4ea3d1767cda5cd53739d1405d86f5bb6cfa5022d8f

USER root
# Preserve the entry points used by the existing local storage scripts and tests.
RUN ln -s /usr/bin/silo /usr/local/bin/minio \
    && ln -s /usr/bin/mcli /usr/local/bin/mc
ENTRYPOINT ["/usr/local/bin/minio"]
