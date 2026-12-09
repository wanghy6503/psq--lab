# syntax=docker/dockerfile:1.7
# PostgreSQL node: PostgreSQL + Patroni + pgBackRest (archive-push/get and TLS server) + pgaudit + credcheck.
# Patroni reaches etcd through python3-etcd, which the patroni package only lists as one of several
# alternative DCS clients, so it is installed explicitly.
# Node identity (name, scope, addresses, DCS hosts) is injected at run time through PATRONI_* and
# PGBR_* environment variables; everything shared by all nodes is baked into the image.
ARG DEBIAN_IMAGE
FROM ${DEBIAN_IMAGE}

ARG PG_MAJOR
ARG PG_VERSION
ARG PGAUDIT_VERSION
ARG CREDCHECK_VERSION
ARG PGBACKREST_VERSION
ARG PATRONI_VERSION
# Fingerprint of the PostgreSQL apt repository signing key; the build fails if the downloaded key differs.
ARG PGDG_KEY_FPR=B97B0AFCAA1A47F044F244A07FCC7D46ACCC4CF8

ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 PG_MAJOR=${PG_MAJOR}

# A fixed uid/gid lets certificate and secret files be chowned before the node starts.
RUN groupadd -r -g 999 postgres \
 && useradd -r -u 999 -g postgres -d /var/lib/postgresql -s /bin/bash postgres \
 && apt-get update \
 && apt-get upgrade -y --no-install-recommends \
 && apt-get install -y --no-install-recommends ca-certificates curl gnupg tini \
 && install -d /usr/share/postgresql-common/pgdg /etc/postgresql-common/createcluster.d \
 && curl -fsSL -o /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc https://www.postgresql.org/media/keys/ACCC4CF8.asc \
 && gpg --show-keys --with-colons /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc | grep -q "^fpr:::::::::${PGDG_KEY_FPR}:" \
 && . /etc/os-release \
 && echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.asc] https://apt.postgresql.org/pub/repos/apt ${VERSION_CODENAME}-pgdg main ${PG_MAJOR}" > /etc/apt/sources.list.d/pgdg.list \
 && echo 'create_main_cluster = false' > /etc/postgresql-common/createcluster.d/no-main-cluster.conf \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      postgresql-${PG_MAJOR}=${PG_VERSION} \
      postgresql-client-${PG_MAJOR}=${PG_VERSION} \
      postgresql-${PG_MAJOR}-pgaudit=${PGAUDIT_VERSION} \
      postgresql-${PG_MAJOR}-credcheck=${CREDCHECK_VERSION} \
      pgbackrest=${PGBACKREST_VERSION} \
      patroni=${PATRONI_VERSION} \
      python3-etcd \
 && apt-get purge -y gnupg && apt-get autoremove -y \
 && rm -rf /var/lib/apt/lists/* \
 && install -d -o postgres -g postgres -m 0700 /var/lib/postgresql/data \
 && install -d -o postgres -g postgres -m 0750 /var/spool/pgbackrest /var/log/pgbackrest /var/run/postgresql /etc/pgbackrest/conf.d

COPY --chmod=0644 patroni.yml /etc/patroni/patroni.yml
COPY --chmod=0644 pgbackrest.conf /etc/pgbackrest/pgbackrest.conf
COPY --chmod=0755 entrypoint.sh /usr/local/bin/pg-node-entrypoint.sh
RUN chown postgres:postgres /etc/pgbackrest/conf.d

ENV PATH=/usr/lib/postgresql/${PG_MAJOR}/bin:${PATH} \
    PATRONI_POSTGRESQL_BIN_DIR=/usr/lib/postgresql/${PG_MAJOR}/bin

USER postgres
WORKDIR /var/lib/postgresql
VOLUME ["/var/lib/postgresql/data"]
EXPOSE 5432 8008 8432
ENTRYPOINT ["/usr/bin/tini", "--", "/usr/local/bin/pg-node-entrypoint.sh"]
