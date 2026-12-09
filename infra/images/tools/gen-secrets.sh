#!/bin/sh
# Generates random credentials (once) and distributes copies to per-consumer directories.
# Reads lines from stdin:  <consumer> <uid> <gid> <secret-name> [<secret-name>...]
# Layout under /secrets (a named volume):
#   /secrets/_all/<secret-name>          master copy, root-only
#   /secrets/<consumer>/<secret-name>    mounted read-only into the consumer's containers
# Existing secrets are never regenerated, so credentials survive cluster rebuilds unless the
# volume itself is removed.
set -eu
umask 077
mkdir -p /secrets/_all
while read -r consumer uid gid names; do
  [ -z "${consumer:-}" ] && continue
  case "$consumer" in \#*) continue ;; esac
  mkdir -p "/secrets/$consumer"
  for n in $names; do
    if [ ! -s "/secrets/_all/$n" ]; then
      # Drawn again until it holds upper case, lower case and a digit, which the database password
      # policy requires of every role.
      while :; do
        p=$(openssl rand -base64 48 | tr -d '/+=\n' | cut -c1-40)
        case "$p" in *[0-9]*) ;; *) continue ;; esac
        case "$p" in *[A-Z]*) ;; *) continue ;; esac
        case "$p" in *[a-z]*) break ;; esac
      done
      printf '%s' "$p" > "/secrets/_all/$n"
      echo "generated $n"
    fi
    cp "/secrets/_all/$n" "/secrets/$consumer/$n"
  done
  chown -R "$uid:$gid" "/secrets/$consumer"
  chmod 0700 "/secrets/$consumer"
  chmod 0400 "/secrets/$consumer"/*
done
