# syntax=docker/dockerfile:1.7
# pgBackRest repository host. Runs the pgBackRest TLS server that PostgreSQL nodes push WAL to,
# owns the encrypted repository volume, and drives backups that are taken from standbys.
# The same image also runs pgbackrest_exporter against the repository.
ARG DEBIAN_IMAGE
FROM ${DEBIAN_IMAGE}

ARG PGBACKREST_VERSION
ARG PGBACKREST_EXPORTER_URL
ARG PGBACKREST_EXPORTER_SHA256
ARG PGDG_KEY_FPR=B97B0AFCAA1A47F044F244A07FCC7D46ACCC4CF8

ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8

RUN groupadd -r -g 999 postgres \
 && useradd -r -u 999 -g postgres -d /var/lib/pgbackrest -s /bin/bash postgres \
 && apt-get update \
 && apt-get upgrade -y --no-install-recommends \
 && apt-get install -y --no-install-recommends ca-certificates curl gnupg tini \
 && install -d /usr/share/postgresql-common/pgdg \
 && curl -fsSL -o /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc https://www.postgresql.org/media/keys/ACCC4CF8.asc \
 && gpg --show-keys --with-colons /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc | grep -q "^fpr:::::::::${PGDG_KEY_FPR}:" \
 && . /etc/os-release \
 && echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.asc] https://apt.postgresql.org/pub/repos/apt ${VERSION_CODENAME}-pgdg main" > /etc/apt/sources.list.d/pgdg.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends pgbackrest=${PGBACKREST_VERSION} \
 && curl -fsSL -o /tmp/exporter.tgz "${PGBACKREST_EXPORTER_URL}" \
 && echo "${PGBACKREST_EXPORTER_SHA256}  /tmp/exporter.tgz" | sha256sum -c - \
 && mkdir -p /opt/pgbackrest_exporter && tar -xzf /tmp/exporter.tgz -C /opt/pgbackrest_exporter --strip-components=1 \
 && install -m 0755 /opt/pgbackrest_exporter/pgbackrest_exporter /usr/local/bin/pgbackrest_exporter \
 && rm /opt/pgbackrest_exporter/pgbackrest_exporter \
 && rm -f /tmp/exporter.tgz \
 && apt-get purge -y gnupg curl && apt-get autoremove -y && rm -rf /var/lib/apt/lists/* \
 && install -d -o postgres -g postgres -m 0750 /var/lib/pgbackrest /var/log/pgbackrest /var/spool/pgbackrest /etc/pgbackrest/conf.d

COPY --chmod=0644 pgbackrest.conf /etc/pgbackrest/pgbackrest.conf
COPY --chmod=0755 entrypoint.sh /usr/local/bin/repo-entrypoint.sh

USER postgres
VOLUME ["/var/lib/pgbackrest"]
EXPOSE 8432 9854
ENTRYPOINT ["/usr/bin/tini", "--", "/usr/local/bin/repo-entrypoint.sh"]
CMD ["server"]
