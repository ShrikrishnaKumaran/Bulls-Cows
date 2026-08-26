# Bulls & Cows — Spring Boot backend

Java/Spring Boot replacement for the original Node/Express server. The React
frontend and the MongoDB Atlas database are unchanged.

## Running locally

The whole stack (frontend + backend + Redis) runs from the **project root**:

```bash
docker compose up -d --build     # then open http://localhost:8080
```

Redis only, with the backend from your IDE or the Maven wrapper:

```bash
docker compose up -d redis
cd Backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Ports: **8080** nginx (single origin), **5000** REST, **5001** Socket.IO,
**6379** Redis.

## Configuration

Reads the same `Backend/.env` the Node server used. Two things matter:

- **`MONGO_URI` must include the database name.** Mongoose defaulted to a db
  literally named `test` when the path was empty; Spring refuses to start
  without it. The live data is in `/test`.
- `REDIS_HOST` / `REDIS_PORT` default to `localhost:6379`. Compose overrides the
  host to `redis`. Managed providers usually hand out a single URL instead —
  set `SPRING_DATA_REDIS_URL` for those.

## Tests

```bash
./mvnw test                        # 80 tests; needs MONGO_URI + Redis
node src/test/e2e/game-e2e.cjs     # 48 checks; needs the app running
```

The E2E script drives the server with real `socket.io-client` instances — the
same library the React app uses — so protocol, event names, payload keys and ack
shapes are exercised for real. Java tests run against the live Atlas cluster and
clean up after themselves; they never modify pre-existing accounts.

`app.socket.enabled=false` in `src/test/resources/application.properties`,
because Spring caches several application contexts per run and a fixed listener
port cannot be bound twice.

## Two ports — and how the stack handles it

netty-socketio binds **its own Netty listener** and offers no way to share
Tomcat's port, so the backend serves REST on 5000 and Socket.IO on 5001. The
Node server did both from one port.

The frontend container solves this: nginx (`Frontend/nginx.conf`) serves the
React build and proxies `/api` → 5000 and `/socket.io` → 5001, so the browser
sees a **single origin** on port 8080 and `VITE_API_URL` / `VITE_SOCKET_URL` can
stay empty. Verified end to end — the 48-check E2E passes through nginx,
WebSocket upgrade included.

Deploying without that proxy (for example, exposing the backend directly on one
platform port) fails in a specific way: REST and login work, and online
multiplayer silently does not, because `/socket.io` on port 5000 returns 401
from the security chain. Either front the backend with a proxy, or run it as two
services and point `VITE_SOCKET_URL` at the Socket.IO one — Redis keeps game
state coherent across instances.

Hosting is deliberately not configured yet; `railway.json` was removed since it
described the Node build (`NIXPACKS` + `npm start`).

## Frontend change

Exactly one line, in `Frontend/src/services/socket.js`: the JWT is sent as
`query: { token }` rather than `auth: { token }`. netty-socketio never exposes
the CONNECT packet's auth payload to the server — verified on 2.0.12 and 2.0.14
— whereas a query parameter rides along on the first Engine.IO request.

`Frontend/vite.config.js` also proxies `/socket.io` to port 5001 for local dev.

## Notable differences from the Node backend

Deliberate fixes, all covered by tests:

- Friend mutations touch two documents and now run in a transaction; the
  original issued two independent saves.
- Search input is regex-quoted — `a(b` previously threw a 500.
- Unmatched routes return `404 {"message":"Route not found"}` instead of a 500.
- The raw failing JWT is no longer logged.
- Room-code generation is bounded rather than unboundedly recursive.
- Redis TTLs reap abandoned games and stale presence; the Node version leaked
  both until restart.
- `submit-guess` holds a per-room lock. Node relied on its single-threaded event
  loop for that, which the JVM does not provide.
