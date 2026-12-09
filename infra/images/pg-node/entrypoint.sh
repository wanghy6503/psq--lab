#!/bin/sh
# Starts the pgBackRest TLS server (so the repository host can take backups from this node)
# and then hands the process over to Patroni, which owns the PostgreSQL lifecycle.
set -eu

secret() { cat "/secrets/$1"; }

export PATRONI_SUPERUSER_PASSWORD="$(secret postgres)"
export PATRONI_REPLICATION_PASSWORD="$(secret replicator)"
export PATRONI_REWIND_PASSWORD="$(secret rewinder)"
export PATRONI_RESTAPI_PASSWORD="$(secret patroni-rest)"
export PATRONI_ETCD3_PASSWORD="$(secret etcd-patroni)"

: "${PGBR_REPO_HOST:?repository host is required}"
: "${PGBR_TLS_CLIENTS:?client certificate names allowed to reach this node are required}"
{
  echo "[global]"
  echo "repo1-host=${PGBR_REPO_HOST}"
  # One line per client certificate name: the value after "=" is a list of stanzas, not of clients.
  for c in $(echo "$PGBR_TLS_CLIENTS" | tr ',' ' '); do
    echo "tls-server-auth=${c}=ecif"
  done
} > /etc/pgbackrest/conf.d/node.conf

# Patroni merges every YAML file of its configuration directory in name order. The shared file is
# always first; a disaster-recovery site adds a standby_cluster section that makes the site's leader
# replicate from the hosts in PGPOC_STANDBY_HOSTS (comma separated) instead of accepting writes.
confdir=/tmp/patroni.d
mkdir -p "$confdir"
cp /etc/patroni/patroni.yml "$confdir/00-shared.yml"
rm -f "$confdir/50-standby.yml"
if [ -n "${PGPOC_STANDBY_HOSTS:-}" ]; then
  cat > "$confdir/50-standby.yml" <<YML
bootstrap:
  dcs:
    standby_cluster:
      host: ${PGPOC_STANDBY_HOSTS}
      port: 5432
      primary_slot_name: ${PGPOC_STANDBY_SLOT:-ecif_dr}
      create_replica_methods: [basebackup]
      restore_command: pgbackrest --stanza=ecif archive-get %f "%p"
YML
fi

# Keep the TLS server alive independently of Patroni restarts; tini reaps it on shutdown.
( while :; do pgbackrest server || true; sleep 2; done ) &

exec patroni "$confdir"
