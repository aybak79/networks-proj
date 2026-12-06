# Networks Project

This repository contains the Link chat application: a Spring Boot backend (server) and a React frontend powered by Vite (client). One laptop runs the server and each team member's phone is a client on the same Wi-Fi.

- **Server:** Spring Boot 4 on Java 21, port `8080`, H2 file database in `data/`
- **Client:** React + Vite web app, port `5173`
- **Protocols:** RAW (custom JSON over WebSocket) and STOMP over WebSocket, selectable in Settings

## Features

- User registration and login (BCrypt + JWT) with persistent message history
- Real-time chat over two application-layer protocols that interoperate
- Delivery and read receipts, online/offline presence, unread counts
- Automatic reconnect and catch-up of missed messages (no loss, no duplication)
- Server metrics page (connections, messages, bytes, latency, catch-up time)
- Heartbeat: a phone that loses its connection (for example airplane mode) is detected and removed within about 10 seconds
- Optional symmetric end-to-end encryption per chat using AES-256-GCM

## Backend quick start

### Prerequisites

- Java 21

### Start the server

```bash
cd server
./mvnw spring-boot:run
```

The server is ready when it reports that it started on port `8080`. Keep this terminal open and run only one backend at a time (two instances clash on port `8080` and on the database file in `data/`).

## Frontend quick start

### Prerequisites

- Node.js `20.19.0+` or `22.12.0+`
- npm (included with Node.js)
- Git, if you are cloning the repository

The supported frontend prerequisites and dependency overview are listed in [`client/requirements.md`](client/requirements.md).

### Install dependencies

From the repository root:

```bash
cd client
npm install
```

`npm install` uses [`client/package-lock.json`](client/package-lock.json) to install the exact locked dependency versions.

### Start the development server

Start the backend first, then:

```bash
npm run dev -- --host
```

The `--host` flag lets other devices on the network (the phones) reach the page. Vite will print two addresses, for example:

```text
Local:   http://localhost:5173/
Network: http://192.168.x.x:5173/
```

- **Laptop:** open the `Local` address.
- **Phones:** open the `Network` address in the phone's browser.

Vite provides hot module replacement, so most source changes appear immediately without restarting the server. The browser only talks to the Vite server: it forwards `/api`, `/ws-raw` and `/ws-stomp` to the backend. If the backend runs on a different computer, start Vite with `BACKEND=<server-ip>:8080 npm run dev -- --host`.

### Available commands

Run these commands from the `client` directory:

| Command | Purpose |
| --- | --- |
| `npm run dev -- --host` | Start the development server, reachable from phones |
| `npm run dev` | Start the development server on this computer only |
| `npm run build` | Create a production build in `client/dist` |
| `npm run preview` | Preview the production build locally |
| `npm run lint` | Check the frontend source with ESLint |

## Using the app

1. **Register** an account on each phone (username and a password of at least 6 characters). You are logged in automatically after registering.
2. **Start a chat:** on the chats screen tap the round add button, pick the other user in "Select a user", then tap **Start chat**. The other user must have registered first.
3. **Send messages.** Status ticks show sent, delivered and read, and the chat list shows unread badges.
4. **Choose the protocol** in **Settings** (RAW or STOMP). Messages are delivered between users even if they use different protocols.
5. **Metrics:** open the Metrics page for live server statistics (active and total connections, messages, data, uptime, average delivery latency, bytes per message for RAW and STOMP, last catch-up time). The same data is available at `GET /api/metrics`. The counters are kept in the server's memory, so restarting the backend resets them.

## Symmetric end-to-end encryption

Open a chat on each phone, enter the same **Shared secret**, and save it. Agree on the secret in person; it is stored only in that account's browser local storage and is never sent to the server. The two usernames (sorted so both devices use the same order) are the PBKDF2 salt. The client derives a 256-bit key with PBKDF2-HMAC-SHA-256 (210,000 iterations), then encrypts each message with AES-256-GCM from `@noble/ciphers`; `@noble/hashes` supplies PBKDF2. Each message has a fresh 12-byte nonce and the GCM authentication tag. The wire/storage body is `E2E1:` followed by Base64 of nonce + ciphertext + tag.

The server saves, forwards, and logs that opaque body. The receiving client decrypts live messages, RAW SYNC, REST history, and conversation previews before showing them. With no secret or a wrong secret, encrypted content appears as **🔒 Encrypted message**. Sending is disabled until a secret has been saved. Encrypted bodies still use the server's 2,000-character limit; the composer caps input at 1,400 characters and reports if UTF-8 expansion still makes the encrypted body too long.

Limitations: both people must agree on and enter the same secret out of band. If a person loses it, that device cannot read the encrypted history. The server still sees who talks to whom, message timing, and message sizes. This is shared-secret encryption rather than a public-key key exchange, and it does not hide account or traffic metadata.

## Heartbeat (dead connection detection)

A phone that silently disappears (airplane mode, Wi-Fi dropped, battery died) does not close its TCP connection, so without a heartbeat the server would keep counting it as connected.

| Protocol | How it works | Where |
| --- | --- | --- |
| RAW | The server sends a WebSocket ping frame to every socket every 3 s. Browsers answer with a pong automatically. A socket with no pong or message for 9 s is closed and removed (connection count and presence are updated). | `RawChatWebSocketHandler.java` (`pingAll`, `handlePongMessage`) |
| STOMP | STOMP heartbeats are enabled on the simple broker (3 s in each direction) and on the client. The broker drops a client that stays silent, and the client closes the socket if the server's heartbeats stop. | `StompConfig.java`, `client/src/services/realtime/stompTransport.js` |

**How to test it**

1. Log in on two phones and open the Metrics page on the laptop or one phone.
2. Put one phone in airplane mode.
3. **Active connections** should drop within about 10 seconds. For RAW the server terminal prints `No pong, dropping ...`.
4. Turn airplane mode off. The phone reconnects by itself and catches up on missed messages.

Repeat once with RAW and once with STOMP selected in Settings.

### Recommended development workflow

1. Install Node.js and Java 21 and verify them:

   ```bash
   node --version
   npm --version
   java -version
   ```

2. Install frontend dependencies:

   ```bash
   cd client
   npm install
   ```

3. Run the quality checks:

   ```bash
   npm run lint
   npm run build
   ```

4. Start the backend in one terminal (`cd server && ./mvnw spring-boot:run`) and the frontend in another (`cd client && npm run dev -- --host`).

5. Open the URL printed by Vite and use the browser developer tools to inspect warnings or errors.

### Troubleshooting

**`npm` or `node` is not recognized**

Install Node.js, restart the terminal, and verify the installation with `node --version` and `npm --version`.

**Dependency or lockfile issues**

Run `npm install` from `client`, not from the repository root. If dependencies become incomplete, remove only `client/node_modules` and run `npm install` again.

**The page is blank or does not update**

Check the terminal running Vite and the browser console for errors. Confirm that the URL is the Vite URL printed after `npm run dev`.

**"Cannot connect to the server"**

Check that the backend is running (`http://localhost:8080/api/metrics` should return JSON) and that Vite was started from the `client` folder.

**Phones cannot open the page**

Use the `Network` address, not `localhost`, and start Vite with `--host`. Check that the phone and laptop are on the same Wi-Fi, that the laptop firewall allows Node and Java, and that the Wi-Fi does not isolate clients.

**Registration or login fails from a phone**

The backend only accepts pages served from `localhost`, `127.0.0.1` and `192.168.*.*`. If your network uses another range (for example `10.*` or `172.*`), add it to the allowed origins in `server/src/main/java/com/networksproj/server/config/SecurityConfig.java` and restart the backend.

**Port 8080 already in use, or metrics do not reset on restart**

An old backend is still running. Find it with `lsof -i :8080`, stop it with `kill <PID>`, then start a single instance.

**Database errors after pulling new code**

Stop the backend, delete the local `data/` folder (it is not committed), and start the backend again.

## Project structure

```text
client/                         React + Vite web app
├── src/
│   ├── components/             Reusable UI components
│   ├── pages/                  Application pages and routes
│   ├── services/realtime/      One transport per protocol (RAW, STOMP)
│   ├── context/                Shared app state
│   └── styles/                 Shared styling
├── package.json                Scripts and frontend dependencies
├── package-lock.json           Locked dependency versions
└── vite.config.js              Vite configuration and backend proxy
server/                         Spring Boot backend
└── src/main/java/com/networksproj/server/
    ├── config/                 Security, STOMP and WebSocket configuration
    ├── handler/                RAW WebSocket handler
    ├── controller/             REST endpoints (auth, messages, conversations, metrics)
    ├── service/                Chat, dispatcher, presence, metrics, JWT
    ├── repository/             Spring Data JPA repositories
    └── model/, dto/, security/
```

## Message format (RAW protocol)

Every frame is one JSON object `{id, type, from, to, body, timestamp}`. Types: `JOIN`, `CHAT`, `ACK`, `SYNC`, `DELIVERED`, `READ`, `PRESENCE`, `ERROR`.

JOIN (client → server):

```json
{ "id": "message_id", "type": "JOIN", "from": "username", "to": null, "body": "last_timestamp", "timestamp": 0 }
```

CHAT (client → server → recipient):

```json
{ "id": "message_id", "type": "CHAT", "from": "sender", "to": "recipient", "body": "message", "timestamp": 0 }
```

ACK (server → sender):

```json
{ "id": "ack_id", "type": "ACK", "from": "server", "to": "sender", "body": "original_message_id", "timestamp": 0 }
```

SYNC (server → joining client):

```json
{ "id": "message_id", "type": "SYNC", "from": "sender", "to": "recipient", "body": "message", "timestamp": 0 }
```

DELIVERED (recipient → server → original sender; `body` is the id of the delivered message):

```json
{ "id": "delivered_id", "type": "DELIVERED", "from": "recipient", "to": "sender", "body": "original_message_id", "timestamp": 0 }
```

ERROR (server → client):

```json
{ "id": "error_id", "type": "ERROR", "from": "server", "to": "recipient", "body": "error_description", "timestamp": 0 }
```
