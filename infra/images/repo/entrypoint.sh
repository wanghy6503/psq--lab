#!/bin/sh
# Renders the per-deployment part of the pgBackRest configuration and starts either the TLS
# server (default) or the metrics exporter.
#   PGBR_PG_HOSTS     space separated PostgreSQL hosts of the stanza, e.g. "pg-a1 pg-a2 pg-a3"
#   PGBR_TLS_CLIENTS  comma separated certificate names allowed to connect (defaults to the hosts)
set -eu
: "${PGBR_PG_HOSTS:?PostgreSQL hosts are required}"
clients="${PGBR_TLS_CLIENTS:-$(echo "$PGBR_PG_HOSTS" | tr ' ' ',')}"

conf=/etc/pgbackrest/conf.d/deployment.conf
{
  echo "[global]"
  echo "repo1-cipher-pass=$(cat /secrets/cipher-pass)"
  # One line per client certificate name: the value after "=" is a list of stanzas, not of clients.
  for c in $(echo "$clients" | tr ',' ' '); do
    echo "tls-server-auth=${c}=ecif"
  done
  echo "[ecif]"
  i=1
  for h in $PGBR_PG_HOSTS; do
    echo "pg${i}-host=${h}"
    echo "pg${i}-host-type=tls"
    echo "pg${i}-host-ca-file=/pki/ca.crt"
    echo "pg${i}-host-cert-file=/pki/node.crt"
    echo "pg${i}-host-key-file=/pki/node.key"
    echo "pg${i}-path=/var/lib/postgresql/data/pgdata"
    echo "pg${i}-socket-path=/var/run/postgresql"
    i=$((i + 1))
  done
} > "$conf"
chmod 0600 "$conf"

case "${1:-server}" in
  server)   exec pgbackrest server ;;
  exporter) exec pgbackrest_exporter --web.listen-address=:9854 --collect.interval=60 ;;
  *)        exec "$@" ;;
esac
