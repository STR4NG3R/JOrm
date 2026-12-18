#!/usr/bin/env bash
# JOrm migrations from the terminal (Maven projects).
#
#   ./jorm-migrate.sh create NAME     empty migration
#   ./jorm-migrate.sh generate NAME   migration with the entities-vs-database difference
#   ./jorm-migrate.sh run             apply pending migrations
#   ./jorm-migrate.sh revert          revert the most recent migration
#   ./jorm-migrate.sh show            list applied and pending migrations
#
# Reads jorm.properties from the classpath, or the file in $JORM_CONFIG.
# Run it from the root of the project that depends on JOrm.
set -euo pipefail

if [ $# -lt 1 ]; then
  sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'
  exit 1
fi

opts=()
if [ -n "${JORM_CONFIG:-}" ]; then
  opts+=("-Djorm.config=${JORM_CONFIG}")
fi

exec mvn -q compile exec:java \
  -Dexec.mainClass=io.github.str4ng3r.migration.MigrationCli \
  -Dexec.args="$*" \
  "${opts[@]+"${opts[@]}"}"
