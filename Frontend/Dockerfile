# Bulls & Cows frontend — React + Vite, served by nginx.
#
# Multi-stage: Node builds the bundle, then only the static output ships in an
# nginx image. Vercel deployment is unaffected; this is for running the whole
# stack locally (or anywhere that prefers one container per service).

# ── Build ───────────────────────────────────────────────────────────────────
FROM node:20-alpine AS build
WORKDIR /build

# Install deps first so this layer is cached until the lockfile changes.
COPY package.json package-lock.json ./
RUN npm ci

COPY . .

# Build-time config is written to .env.production rather than exported as shell
# variables. Vite gives process.env precedence over .env files and treats an
# empty string as "set", so exporting a blank VITE_* silently wipes the value
# from .env — which is exactly how the Google client id ended up missing from
# the bundle. A file avoids that precedence entirely.
#
# The Google OAuth client id is public (it ships inside the bundle by design)
# and defaults to whatever .env holds. Override it for a different client with:
#   docker compose build --build-arg VITE_GOOGLE_CLIENT_ID=<id> frontend
ARG VITE_GOOGLE_CLIENT_ID=

# Write the env file in its own layer, then build in another. Doing both in one
# RUN produced a bundle with the client id missing — the file must exist as a
# committed layer before Vite loads its configuration.
#
# Empty API/socket URLs make the client use same-origin paths, which nginx
# proxies to the backend.
RUN GOOGLE_ID="${VITE_GOOGLE_CLIENT_ID:-$(grep -h '^VITE_GOOGLE_CLIENT_ID=' .env 2>/dev/null | cut -d= -f2- | tr -d '\r')}" \
 && printf 'VITE_API_URL=\nVITE_SOCKET_URL=\nVITE_GOOGLE_CLIENT_ID=%s\n' "$GOOGLE_ID" > .env.production \
 && echo "Configured VITE_GOOGLE_CLIENT_ID=${GOOGLE_ID:-<empty>}"

RUN npm run build \
 && grep -q "$(grep '^VITE_GOOGLE_CLIENT_ID=' .env.production | cut -d= -f2- | cut -c1-12)" dist/assets/*.js \
    || (echo "ERROR: Google client id was not inlined into the bundle" && exit 1)

# ── Runtime ─────────────────────────────────────────────────────────────────
FROM nginx:1.27-alpine AS runtime

COPY --from=build /build/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf

EXPOSE 8080

# 127.0.0.1, not localhost: inside the container "localhost" resolves to ::1
# first, and nginx listens on IPv4 only — so a localhost probe is refused even
# though the server is healthy.
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget -q --spider http://127.0.0.1:8080/ || exit 1

CMD ["nginx", "-g", "daemon off;"]
