# Cryndal Chat

**Open-source, zero-server, end-to-end encrypted messenger** by **Cryndal Software**.

- **Package:** `com.cryndal.chat`
- **Version:** `1.1`
- **Minimum Android:** Android 5.0 (API 21)
- **Telemetry / Ads / Trackers:** None
- **Central Database:** None

---

## Features

- **End-to-End Encrypted Messaging:** All messages and voice notes are encrypted on-device before leaving your phone using **ECDH (`secp256r1`)**, **HKDF-SHA256**, and **AES-256-GCM**.
- **Rich Text Chat:**
  - Reply / quote messages
  - Quick emoji reactions
  - Edit & delete sent messages (synced across devices)
  - Read receipts (`SENT` → `DELIVERED` → `SEEN`) and typing indicator (toggleable in Settings)
  - Message search & pin message banner
  - Disappearing messages timer (`Off`, `1 hour`, `24 hours`, `7 days`)
  - In-chat fullscreen image preview
- **Encrypted Voice Notes:** Lightweight AAC/M4A voice clips (`24 kbps`, `16 kHz` mono, max 25s) with inline play/pause that work reliably across public Nostr relays as well as LAN, Wi-Fi Direct, and Bluetooth.
- **Offline & Same-Network Mesh:** Works without internet over **Bluetooth Mesh**, **Wi-Fi Direct**, and **Same Wi-Fi (mDNS/TCP)** with direct encrypted file transfer.
- **Cross-City Serverless Relays:** Uses public open-source **Nostr WebSocket relays** (`wss://nos.lol`, `wss://relay.damus.io`, `wss://relay.primal.net`, `wss://offchain.pub`, `wss://relay.nostr.bg`, `wss://nostr.oxtr.dev`) plus full support for **custom user-configured relays**.
- **Optional Zero-Metadata `ntfy.sh` Wake-Up:** Subscribes to a random private topic and sends only an empty `"1"` ping to wake the peer's app to fetch encrypted events from Nostr relays. Message content, images, and phone numbers are never sent to `ntfy`.
- **In-App Updates & Transparency:** Checks GitHub Releases (`owner/repo`) configured in **Settings → App Updates**.

---

## Cryptography & Privacy Architecture

| Component | Algorithm / Protocol |
|---|---|
| Key Exchange | ECDH (`secp256r1` / P-256) |
| Key Derivation | HKDF-SHA256 |
| Payload Encryption | AES-256-GCM with AAD |
| Relay Event Signing | BIP-340 Schnorr (`secp256k1`) |
| Phone Number Lookup | Salted SHA-256 lookup tag + AES-256-GCM encrypted card (phone number never stored in plaintext on relays) |
| Local Storage | On-device Room SQLite + DataStore Preferences |

---

## Build & Size Optimization

Release builds enable **R8 code minification**, **resource shrinking**, and **PNG crunching** (`app/build.gradle.kts` + `proguard-rules.pro`) to keep the APK compact while maintaining compatibility down to Android 5.0 (`minSdk = 21`).

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

- **Source Code:** [https://github.com/cryndal-software/Cryndal-Chat-experimental](https://github.com/cryndal-software/Cryndal-Chat-experimental)
- **Bug Reports:** [report.cryndal@gmail.com](mailto:report.cryndal@gmail.com)

---

## Privacy Policy

- **No central account or database:** Cryndal Chat does not collect, sell, or store your messages, voice notes, contacts, or location on any Cryndal Software server.
- **End-to-end encryption:** Text messages and voice notes are encrypted on your device (`ECDH P-256`, `HKDF-SHA256`, `AES-256-GCM`) before being transmitted over public/custom Nostr relays or local Bluetooth / Wi-Fi mesh.
- **Phone number lookup privacy:** If you link a phone number, only a salted SHA-256 lookup tag and an encrypted card are published so friends can find you; your plain phone number is never stored publicly on relays.
- **Optional `ntfy.sh` wake-up ping:** When enabled, only an empty wake-up signal (`"1"`) is sent to a random private topic. Message content, images, and phone numbers are never sent to `ntfy`.
- **On-device storage & control:** Chats, media, keys, and settings stay locally on your device. You can enable disappearing messages, clear media cache, or wipe everything anytime under **Profile & Settings**.
- **Optional update checks:** When checking for updates, the app queries the configured GitHub repository releases API.
- **No ads, trackers, or analytics.**
- **Contact:** For bug reports or privacy questions, email **report.cryndal@gmail.com**.

---

## License

Cryndal Chat source code is licensed under the Mozilla Public License 2.0 (MPL-2.0). See [LICENSE](LICENSE) for the full license text.

Cryndal Chat is a Cryndal Software project. Cryndal Software trademarks, logos, icons and brand assets are not covered by the source code license. See [`TRADEMARK.md`](TRADEMARK.md) and the [Cryndal brand repository](https://github.com/cryndal-software/brand) for the brand guidelines and trademark policy.

**Cryndal Chat** — by Cryndal Software.
