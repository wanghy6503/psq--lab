#!/bin/sh
# Runs the control CLI. When the project directory is mounted (development), a jar built there
# takes precedence over the one baked into the image so code changes need no image rebuild. The
# jar is copied first, so a rebuild during a long run cannot pull classes out from under the JVM.
set -eu
jar=/opt/poc/lib/poc-all.jar
if [ -f "${POC_HOME}/build/libs/poc-all.jar" ]; then
  cp "${POC_HOME}/build/libs/poc-all.jar" /tmp/poc-run.jar
  jar=/tmp/poc-run.jar
fi
exec java ${JAVA_OPTS:--Xmx768m} -jar "$jar" "$@"
