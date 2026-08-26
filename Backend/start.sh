#!/bin/sh
# Runs nginx and the Spring app in one container.
#
# Render exposes a single port, so nginx binds $PORT and proxies to the two
# internal listeners. The JVM is therefore pinned to fixed internal ports and
# must NOT inherit Render's $PORT -- hence SERVER_PORT below.
set -eu

: "${PORT:=10000}"
export PORT

# Internal, never published. Spring reads server.port from SERVER_PORT, which
# overrides the ${PORT:5000} default in application.yml.
export SERVER_PORT=5000
export SOCKET_PORT=5001

# $PORT is the only variable substituted; everything else in the template is
# nginx runtime syntax ($host, $remote_addr, ...) and must survive verbatim.
envsubst '${PORT}' < /etc/nginx/nginx.conf.template > /etc/nginx/http.d/default.conf

# If either process dies the container should exit so Render restarts it,
# rather than lingering half-up and serving errors.
term() {
  kill -TERM "${java_pid:-}" 2>/dev/null || true
  nginx -s quit 2>/dev/null || true
}
trap term TERM INT

java $JAVA_OPTS -jar /app/app.jar &
java_pid=$!

# Wait for Tomcat before accepting public traffic, so early requests are not
# proxied into a refused connection during the JVM's slow cold start.
i=0
while [ "$i" -lt 90 ]; do
  if wget -q --spider "http://127.0.0.1:${SERVER_PORT}/health" 2>/dev/null; then
    echo "Backend is up; starting nginx on :${PORT}"
    break
  fi
  # Fail fast if the JVM already exited -- otherwise we wait the full 90s.
  if ! kill -0 "$java_pid" 2>/dev/null; then
    echo "Backend process exited during startup" >&2
    wait "$java_pid"
    exit 1
  fi
  i=$((i + 1))
  sleep 2
done

nginx -g 'daemon off;' &
nginx_pid=$!

# Exit as soon as EITHER process stops.
wait -n "$java_pid" "$nginx_pid" 2>/dev/null || wait "$java_pid"
exit $?
