# Synq

> **Music streaming, collaborative Jam rooms, and live sports scores — unified in one Android-first experience.**

Synq combines high-performance audio playback, real-time synced listening sessions, and live cricket scorecards with a TypeScript/Node.js backend and a lightweight web share & deep-link layer.

---

## Highlights

- **Music Streaming** — Clean-architecture Android player powered by **Media3 / ExoPlayer**, featuring playlists, search, synced lyrics, and local caching with Room.
- **Jam Sessions** — Real-time collaborative listening rooms over **Socket.IO**, backed by **Redis** and **MongoDB** for authoritative state resynchronization.
- **Live Sports** — Backend worker-driven live cricket scores and commentary broadcast to connected clients via **Socket.IO** and **Firebase Cloud Messaging (FCM)**.
- **Web Share & Deep Links** — Serverless **Vercel** web layer (`21yash.online`) serving the product landing page, interactive `404` page, **Open Graph / oEmbed** rich previews, and browser fallback views for shared tracks, albums, artists, playlists, and Jams (`synq://` & Android App Links).

---

## Tech Stack

| Layer | Technologies |
|---|---|
| **Android** (`android/`) | Kotlin, Jetpack Compose, Material 3, Hilt, Coroutines & Flow, Media3 / ExoPlayer, Retrofit & OkHttp, Room, Socket.IO, FCM, WorkManager, Jetpack Glance |
| **Backend** (`backend-v2/`) | Node.js ≥ 20, TypeScript (strict), Express 5, MongoDB (Mongoose), Redis (`ioredis`), Socket.IO, JWT Auth, Zod, Pino, Vitest |
| **Web** (`web/`) | Vercel Serverless Functions (`api/share.js`, `api/oembed.js`, `api/index.js`), Static HTML/CSS/JS (`public/`), Open Graph & oEmbed |

---

## Repository Structure

```text
musicsportsapp/
├── android/        # Kotlin + Jetpack Compose Android app (Clean Architecture)
├── backend-v2/     # Node.js + TypeScript REST & Socket.IO API (/api/v1)
│   └── src/
│       ├── config/       # Environment, MongoDB, Redis setup
│       ├── controllers/  # HTTP request handlers
│       ├── jam2/         # Collaborative Jam session engine
│       ├── jobs/         # Background workers (sports polling, etc.)
│       ├── middleware/   # Auth, rate limiting, validation
│       ├── models/       # Mongoose schemas
│       ├── providers/    # Music & sports external provider abstractions
│       ├── routes/       # Express v1 routes
│       ├── services/     # Core business logic
│       ├── utils/        # Shared utilities
│       └── websocket/    # Socket.IO handlers
└── web/            # Vercel web app (landing page, 404, /share, /oembed)
```

---

## Getting Started

### 1. Backend (`backend-v2/`)

Requires **Node.js ≥ 20**, **MongoDB**, and **Redis**.

```bash
cd backend-v2
npm install
npm run dev          # Start development server with tsx watch
```

Useful scripts:

```bash
npm test             # Run Vitest suite
npm run lint:types   # TypeScript type check (tsc --noEmit)
npm run build        # Compile TypeScript (tsc && tsc-alias)
```

### 2. Android (`android/`)

1. Open `android/` in Android Studio (or build via Gradle).
2. Add your API key to `android/local.properties` (or set `API_KEY` in your environment):
   ```properties
   API_KEY=your_api_key_here
   ```
   *(Packaging tasks require `API_KEY` to be configured.)*
3. Build and run on an emulator or device (`minSdk` / `targetSdk` configured via `gradle/libs.versions.toml`).

### 3. Web (`web/`)

Deployed on **Vercel** with Root Directory set to `web`.

Routes configured in [`web/vercel.json`](web/vercel.json):
- `/` — Product landing page ([`web/public/index.html`](web/public/index.html))
- `/track/:id`, `/song/:id`, `/playlist/:id`, `/artist/:id`, `/album/:id`, `/jam/:id` — Share preview pages & deep-link handoff ([`web/api/share.js`](web/api/share.js))
- `/oembed`, `/api/oembed` — oEmbed metadata endpoint ([`web/api/oembed.js`](web/api/oembed.js))

---