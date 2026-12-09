#!/bin/sh
set -e

DB_CONN="${DATABASE_URL:-$POSTGRES_URL}"
if [ -z "$SPRING_DATASOURCE_URL" ] && [ -n "$DB_CONN" ]; then
  proto_stripped="${DB_CONN#*://}"
  case "$proto_stripped" in
    *@*)
      creds="${proto_stripped%%@*}"
      hostpart="${proto_stripped#*@}"
      export SPRING_DATASOURCE_USERNAME="${SPRING_DATASOURCE_USERNAME:-${creds%%:*}}"
      if [ -z "$SPRING_DATASOURCE_PASSWORD" ]; then
        case "$creds" in
          *:*) export SPRING_DATASOURCE_PASSWORD="${creds#*:}" ;;
        esac
      fi
      ;;
    *)
      hostpart="$proto_stripped"
      ;;
  esac
  hostpart="$(printf '%s' "$hostpart" | sed 's/channel_binding=/channelBinding=/g')"
  export SPRING_DATASOURCE_URL="jdbc:postgresql://${hostpart}"
fi

REDIS_CONN="${REDIS_URL:-${KV_URL:-$UPSTASH_REDIS_URL}}"
if [ -z "$SPRING_DATA_REDIS_URL" ] && [ -n "$REDIS_CONN" ]; then
  export SPRING_DATA_REDIS_URL="$REDIS_CONN"
fi

exec java ${JAVA_OPTS:-"-Xmx256m -Xms128m -XX:MaxMetaspaceSize=128m -XX:+UseSerialGC"} -jar /app/app.jar
