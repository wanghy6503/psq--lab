# syntax=docker/dockerfile:1.7
# Operator tooling: issues the private CA, node certificates and generated credentials, and
# serves as the helper that joins a target's network namespace to inject delay, loss or drops.
# The network utilities are used only by the test harness and never ship in production images.
ARG DEBIAN_IMAGE
FROM ${DEBIAN_IMAGE}
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
RUN apt-get update \
 && apt-get upgrade -y --no-install-recommends \
 && apt-get install -y --no-install-recommends ca-certificates openssl iproute2 iptables procps tar \
 && rm -rf /var/lib/apt/lists/*
COPY --chmod=0755 issue-certs.sh gen-secrets.sh /usr/local/bin/
CMD ["/bin/sh"]
