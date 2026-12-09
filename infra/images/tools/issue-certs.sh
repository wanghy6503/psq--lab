#!/bin/sh
# Issues a private CA (once) and one certificate per line read from stdin:
#   <name> <uid> <gid> <dns-san>[,<dns-san>...] [etcd-client]
# Output layout under /pki (a named volume):
#   /pki/_ca/ca.key, /pki/_ca/ca.crt      CA material, root-only
#   /pki/<name>/ca.crt, node.crt, node.key  mounted read-only into the matching container
# The certificate CN equals <name>, which is also what pgBackRest checks for TLS client auth.
# With the optional "etcd-client" flag a second client-only certificate without a CN is issued as
# etcd-client.crt/.key: etcd rejects gateway (HTTP/JSON) requests whose client certificate carries
# a CN once authentication is enabled, and Patroni talks to etcd through that gateway; identity
# then comes from the etcd user credentials while the certificate still proves CA membership.
# Existing certificates are kept unless ROTATE=1, so re-running is idempotent.
set -eu
umask 077
CA_DIR=/pki/_ca
DAYS_CA=3650
DAYS_LEAF=825

mkdir -p "$CA_DIR"
if [ ! -s "$CA_DIR/ca.crt" ]; then
  openssl ecparam -name prime256v1 -genkey -noout -out "$CA_DIR/ca.key"
  openssl req -x509 -new -key "$CA_DIR/ca.key" -sha256 -days "$DAYS_CA" \
    -subj "/O=pgpoc/CN=pgpoc lab CA" \
    -addext "basicConstraints=critical,CA:TRUE,pathlen:0" \
    -addext "keyUsage=critical,keyCertSign,cRLSign" \
    -out "$CA_DIR/ca.crt"
  echo "issued CA"
fi

# issue <dir> <basename> <subject> <extended-key-usage> <subjectAltName or empty>
issue() {
  openssl ecparam -name prime256v1 -genkey -noout -out "$1/$2.key"
  openssl req -new -key "$1/$2.key" -subj "$3" -out "$1/$2.csr"
  printf 'basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature,keyEncipherment\nextendedKeyUsage=%s\n' "$4" > "$1/$2.cnf"
  [ -n "$5" ] && printf 'subjectAltName=%s\n' "$5" >> "$1/$2.cnf"
  openssl x509 -req -in "$1/$2.csr" -CA "$CA_DIR/ca.crt" -CAkey "$CA_DIR/ca.key" -CAcreateserial \
    -days "$DAYS_LEAF" -sha256 -extfile "$1/$2.cnf" -out "$1/$2.crt" 2>/dev/null
  rm -f "$1/$2.csr" "$1/$2.cnf"
}

while read -r name uid gid sans extra; do
  [ -z "${name:-}" ] && continue
  case "$name" in \#*) continue ;; esac
  dir="/pki/$name"
  mkdir -p "$dir"
  if [ -s "$dir/node.crt" ] && [ "${ROTATE:-0}" != "1" ]; then
    echo "kept $name"
  else
    san=$(echo "$sans" | tr ',' '\n' | sed 's/^/DNS:/' | paste -sd, -)
    issue "$dir" node "/O=pgpoc/CN=$name" "serverAuth,clientAuth" "$san"
    # PKCS#8 copy of the key for Java clients, which cannot read the SEC1 form.
    openssl pkcs8 -topk8 -nocrypt -in "$dir/node.key" -outform DER -out "$dir/node.pk8"
    echo "issued $name ($san)"
  fi
  if [ "${extra:-}" = "etcd-client" ] && { [ ! -s "$dir/etcd-client.crt" ] || [ "${ROTATE:-0}" = "1" ]; }; then
    issue "$dir" etcd-client "/O=pgpoc/OU=$name" "clientAuth" ""
    echo "issued $name etcd client certificate (no CN)"
  fi
  cp "$CA_DIR/ca.crt" "$dir/ca.crt"
  chown -R "$uid:$gid" "$dir"
  chmod 0700 "$dir"
  chmod 0600 "$dir"/*.key "$dir"/*.pk8
  chmod 0644 "$dir"/*.crt
done
