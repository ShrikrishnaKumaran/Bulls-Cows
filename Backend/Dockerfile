# Bulls & Cows backend — Spring Boot.
#
# Multi-stage: the JDK and the Maven cache stay in the build stage, so the
# runtime image ships only a JRE and the fat jar.

# ── Build ───────────────────────────────────────────────────────────────────
FROM eclipse-temurin:24-jdk-alpine AS build
WORKDIR /build

# Copy the wrapper and POM first so dependency resolution is cached, and only
# re-runs when the POM actually changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src/ src/
# Tests are skipped here on purpose: they need live MongoDB and Redis, so they
# belong in CI (or `./mvnw test` locally) rather than in an image build.
RUN ./mvnw -B -q clean package -DskipTests

# ── Runtime ─────────────────────────────────────────────────────────────────
FROM eclipse-temurin:24-jre-alpine AS runtime
WORKDIR /app

# nginx fronts both internal listeners on the single port Render publishes;
# envsubst (gettext) renders $PORT into the config at start.
RUN apk add --no-cache nginx gettext

# Run unprivileged: nothing here needs root.
RUN addgroup -S app && adduser -S -G app app

COPY --from=build /build/target/*.jar app.jar
COPY nginx.conf.template /etc/nginx/nginx.conf.template
COPY start.sh /app/start.sh

# Alpine's nginx uses http.d (not conf.d), and its `user nginx;` directive is
# invalid for a non-root master process -- drop it. Logs go to the container's
# stdout/stderr so they land in Render's log stream.
RUN chmod +x /app/start.sh \
 && chown app:app app.jar /app/start.sh \
 && rm -f /etc/nginx/http.d/default.conf \
 && mkdir -p /var/lib/nginx/tmp /var/log/nginx /run/nginx \
 && chown -R app:app /var/lib/nginx /var/log/nginx /run/nginx /etc/nginx/http.d \
 && sed -i '/^user /d' /etc/nginx/nginx.conf \
 && ln -sf /dev/stdout /var/log/nginx/access.log \
 && ln -sf /dev/stderr /var/log/nginx/error.log

USER app

# Render overrides this with its own $PORT; the value only documents intent.
ENV PORT=10000
EXPOSE 10000

# Container memory is the real limit, so let the JVM size its heap from the
# cgroup rather than a hardcoded -Xmx.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0"

# Probes the public nginx port, so it covers both the proxy and the app.
HEALTHCHECK --interval=30s --timeout=3s --start-period=90s --retries=3 \
  CMD wget -q --spider "http://127.0.0.1:${PORT}/health" || exit 1

ENTRYPOINT ["/app/start.sh"]
