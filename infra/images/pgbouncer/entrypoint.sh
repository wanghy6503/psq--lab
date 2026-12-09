#!/bin/sh
# Renders pgbouncer.ini and the auth file, then runs PgBouncer in the foreground.
#   PGB_UPSTREAM_HOST   the PostgreSQL node this pool sits in front of (one pool per node). Clients
#                       list every pool and let the driver pick the one whose node is the primary.
#   PGB_POOL_SIZE, PGB_MAX_CLIENT_CONN  pool sizing
# Client and server connections both require TLS; the server certificate is verified against the CA.
set -eu
: "${PGB_UPSTREAM_HOST:?upstream host is required}"
users=/etc/pgbouncer/userlist.txt
: > "$users"
for f in /secrets/*; do
  u=$(basename "$f")
  printf '"%s" "%s"\n' "$u" "$(cat "$f")" >> "$users"
done
chmod 0600 "$users"
cat > /etc/pgbouncer/pgbouncer.ini <<INI
[databases]
* = host=${PGB_UPSTREAM_HOST} port=5432
[pgbouncer]
listen_addr = 0.0.0.0
listen_port = 6432
unix_socket_dir = /var/run/pgbouncer
auth_type = scram-sha-256
auth_file = ${users}
pool_mode = transaction
default_pool_size = ${PGB_POOL_SIZE:-20}
max_client_conn = ${PGB_MAX_CLIENT_CONN:-500}
server_check_query = select 1
server_lifetime = 600
server_login_retry = 2
query_wait_timeout = 30
client_tls_sslmode = require
client_tls_cert_file = /pki/node.crt
client_tls_key_file = /pki/node.key
client_tls_ca_file = /pki/ca.crt
server_tls_sslmode = verify-full
server_tls_ca_file = /pki/ca.crt
admin_users = ecif_monitor
stats_users = ecif_monitor
ignore_startup_parameters = extra_float_digits
INI
exec pgbouncer /etc/pgbouncer/pgbouncer.ini
