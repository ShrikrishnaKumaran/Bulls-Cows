# Bulls & Cows  🎯

A real-time multiplayer number guessing game with cyberpunk aesthetics.

🌐 **[Play Now](https://bulls-cows-pied.vercel.app/)** | [API & WebSocket Docs](documentation/API_REFERENCE.md)

## 🎮 What is it?

A classic pen-and-paper game reimagined for the web! Two players pick secret numbers and take turns guessing each other's secrets through logical deduction.

**How it works:**
- Pick a secret number with **unique digits** (3 or 4 digits)
- Take turns guessing your opponent's secret
- Get feedback after each guess:
  - 🟢 **Bulls** - Right digit, right position
  - 🟡 **Cows** - Right digit, wrong position
  - ⚫ **Miss** - Wrong digit
- First to crack the code wins!

## ✨ Features

- 🔐 **Secure Auth** - JWT authentication with refresh tokens
- 📱 **Pass & Play** - Offline mode for 2 players on 1 device
- 🌐 **Online 1v1** - Real-time battles via WebSockets
- 🏠 **Room Codes** - Easy 4-character codes to invite friends
- 👥 **Friend System** - Add friends & see who's online
- ⏱️ **Hard Mode** - 30-second turn timer + only last 5 guesses visible
- 🎨 **Cyber UI** - Sleek neon-themed responsive design
- 📲 **PWA** - Install on your home screen for app-like experience

## 🛠️ Tech Stack

| Backend | Frontend |
|---------|----------|
| Java 24 + Spring Boot 3.5 | React 18 + Vite |
| MongoDB (Spring Data) | Zustand (State) |
| netty-socketio (Socket.IO protocol) | Tailwind CSS |
| Redis (shared game state) | React Router v6 |
| JWT Auth (jjwt) | socket.io-client |

## 🚀 Quick Start

**Prerequisites:** Docker (for Redis), Java 24, Node 18+, and a MongoDB
connection string in `Backend/.env` (copy `Backend/.env.example`).

```bash
# Whole stack: frontend + backend + Redis
docker compose up -d --build
```

Then open **http://localhost:8080**. nginx serves the React build and proxies
the API and WebSocket, so everything is on one origin.

For frontend development with hot reload, run Vite directly against the
containerized backend:

```bash
docker compose up -d backend redis
cd Frontend && npm install && npm run dev     # http://localhost:5173
```

Or run the backend from source, with only Redis in Docker:

```bash
docker compose up -d redis
cd Backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Ports: **8080** full stack, **5173** Vite dev server, **5000** REST API,
**5001** Socket.IO, **6379** Redis.

## 🧪 Tests

```bash
cd Backend
./mvnw test                        # 80 tests (needs MONGO_URI + Redis)
node src/test/e2e/game-e2e.cjs     # 48 end-to-end checks (needs the app running)
```

The E2E suite drives the server with real `socket.io-client` instances — the
same library the React app uses — so the wire protocol, event names and payload
shapes are all exercised for real.

## 📚 Documentation

- [Backend setup & architecture](Backend/README.md) — running, config, and the two-port deployment constraint
- [Deployment](DEPLOYMENT.md) — Vercel (frontend) + Render (backend), single-service setup
- [Technical Documentation](documentation/TECHNICAL_DOCUMENTATION.md) — file-by-file explanations *(describes the original Node backend)*
- [API Reference](documentation/API_REFERENCE.md) — REST endpoints and WebSocket events; the contracts still hold, since the migration preserved them

> **Note:** the backend was migrated from Node/Express to Spring Boot. The REST
> and Socket.IO contracts are unchanged, so the API docs remain accurate, but
> the older documents describe the previous implementation.