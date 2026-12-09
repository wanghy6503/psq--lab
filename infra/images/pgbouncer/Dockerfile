# syntax=docker/dockerfile:1.7
# Server-side connection pool in front of the current primary. The upstream address, pool sizes
# and TLS files are rendered from environment variables by the entrypoint.
ARG DEBIAN_IMAGE
FROM ${DEBIAN_IMAGE}
ARG PGBOUNCER_VERSION
ARG PGDG_KEY_FPR=B97B0AFCAA1A47F044F244A07FCC7D46ACCC4CF8
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
RUN groupadd -r -g 999 postgres \
 && useradd -r -u 999 -g postgres -d /var/lib/pgbouncer -s /bin/bash postgres \
 && apt-get update \
 && apt-get upgrade -y --no-install-recommends \
 && apt-get install -y --no-install-recommends ca-certificates curl gnupg tini \
 && install -d /usr/share/postgresql-common/pgdg \
 && curl -fsSL -o /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc https://www.postgresql.org/media/keys/ACCC4CF8.asc \
 && gpg --show-keys --with-colons /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc | grep -q "^fpr:::::::::${PGDG_KEY_FPR}:" \
 && . /etc/os-release \
 && echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.asc] https://apt.postgresql.org/pub/repos/apt ${VERSION_CODENAME}-pgdg main" > /etc/apt/sources.list.d/pgdg.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends pgbouncer=${PGBOUNCER_VERSION} \
 && apt-get purge -y gnupg curl && apt-get autoremove -y && rm -rf /var/lib/apt/lists/* \
 && install -d -o postgres -g postgres -m 0750 /etc/pgbouncer /var/run/pgbouncer
COPY --chmod=0755 entrypoint.sh /usr/local/bin/pgbouncer-entrypoint.sh
USER postgres
EXPOSE 6432
ENTRYPOINT ["/usr/bin/tini", "--", "/usr/local/bin/pgbouncer-entrypoint.sh"]
