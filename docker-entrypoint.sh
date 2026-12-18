#!/bin/sh
set -eu

if [ -n "${RENDER_DATABASE_URL:-}" ] && [ -z "${SPRING_DATASOURCE_URL:-}" ]; then
    # Use Render's separately supplied username and password with a JDBC URL.
    export SPRING_DATASOURCE_URL="jdbc:postgresql://${RENDER_DATABASE_URL##*@}"
fi

exec java -jar /app/app.jar "$@"
