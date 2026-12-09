# syntax=docker/dockerfile:1.7
# Test control node: the `poc` CLI plus the Docker client it uses to drive local engines or remote
# engines over SSH contexts. Built from the project root so the CLI is compiled inside a container
# and the result is identical on every workstation.
ARG TEMURIN_JDK=eclipse-temurin:25-jdk@sha256:83f4a7fc27df94dcc7b8de04d14cbbba8da14406f921e966969c3b09000aa507
ARG TEMURIN_JRE=eclipse-temurin:25-jre@sha256:f9e65324a37f28209ce7dd0e5149a7aa954520ed936fb87813cf6ded2400a112

FROM ${TEMURIN_JDK} AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon -q help
COPY src src
RUN ./gradlew --no-daemon -q shadowJar -x test

FROM ${TEMURIN_JRE}
# Fingerprint of Docker's apt repository signing key; the build fails if the downloaded key differs.
ARG DOCKER_KEY_FPR=9DC858229FC7DD38854AE2D88D81803C0EBFCD88
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 POC_HOME=/opt/poc
# Mirror hiccups are common enough that index and package downloads are retried.
RUN echo 'Acquire::Retries "5";' > /etc/apt/apt.conf.d/80-retries
# The base image also ships a service manager binary outside any package; nothing here uses it, so it
# is removed together with the build-only tools.
RUN apt-get update \
 && apt-get upgrade -y --no-install-recommends \
 && apt-get install -y --no-install-recommends ca-certificates curl gnupg tar \
 && install -d -m 0755 /etc/apt/keyrings \
 && curl -fsSL -o /etc/apt/keyrings/docker.asc https://download.docker.com/linux/ubuntu/gpg \
 && gpg --show-keys --with-colons /etc/apt/keyrings/docker.asc | grep -q "^fpr:::::::::${DOCKER_KEY_FPR}:" \
 && . /etc/os-release \
 && echo "deb [signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu ${VERSION_CODENAME} stable" > /etc/apt/sources.list.d/docker.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends docker-ce-cli docker-compose-plugin docker-buildx-plugin openssh-client \
 && apt-get purge -y gnupg && apt-get autoremove -y && rm -rf /var/lib/apt/lists/* \
 && rm -f /usr/bin/pebble
COPY --from=build /src/build/libs/poc-all.jar /opt/poc/lib/poc-all.jar
COPY versions.lock.yaml /opt/poc/
COPY gradle/libs.versions.toml /opt/poc/gradle/
COPY infra /opt/poc/infra
COPY inventory /opt/poc/inventory
COPY db /opt/poc/db
COPY catalog /opt/poc/catalog
COPY profiles /opt/poc/profiles
COPY licenses /opt/poc/licenses
COPY --chmod=0755 infra/images/harness/poc.sh /usr/local/bin/poc
WORKDIR /work
ENTRYPOINT ["/usr/local/bin/poc"]
