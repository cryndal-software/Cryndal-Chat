# Cryndal Chat

**Cryndal Chat** is a serverless, end-to-end encrypted (E2EE) peer-to-peer Android messaging, voice calling, and secure file-sharing application built with Kotlin, Jetpack Compose, and Material Design 3.

It works without any central Cryndal backend servers—supporting **offline proximity mesh** (Bluetooth, Wi-Fi Direct, same Wi-Fi/Hotspot) as well as **cross-city WAN P2P** (STUN NAT hole-punching, UPnP IGD, and decentralized Nostr relays) with optional **zero-knowledge phone-number lookup**.

---

## Key Features

### 1. Zero-Server Offline & Local Mesh
- **Bluetooth Mesh (BLE + RFCOMM):** Advertises and scans nearby Cryndal nodes via BLE (`BluetoothLeAdvertiser` / `BluetoothLeScanner`) and establishes encrypted RFCOMM sockets for internet-free messaging.
- **Wi-Fi Direct (`WifiP2pManager` + DNS-SD):** Direct high-speed device-to-device connections without a Wi-Fi router or mobile hotspot.
- **Same Wi-Fi / Hotspot (`NsdManager` mDNS):** Automatic local network peer discovery (`_cryndal._tcp`) and direct LAN TCP tunnels.
- **Encrypted Multi-Hop Mesh Relay (`MESH_ENVELOPE`):** Automatically forwards end-to-end encrypted packets across connected Bluetooth, Wi-Fi Direct, and LAN neighbor nodes (up to `TTL = 4` with packet ID deduplication).

### 2. Cross-City WAN P2P (Zero Central Servers)
- **RFC 5389 STUN & NAT Detection:** Discovers the device's public IP/UDP port and NAT type (`Full/Restricted Cone` vs `Symmetric`).
- **UPnP IGD Port Mapping:** Attempts automatic router port forwarding when supported by the local gateway.
- **Simultaneous UDP Hole-Punching + Reliable ARQ:** Establishes direct cross-city peer-to-peer tunnels (`UdpTunnelTransport`) with frame-level acknowledgments.
- **Decentralized Signaling & CGNAT Relay:** Uses BIP-340 Schnorr-signed Nostr relay events (`wss://relay.damus.io`, `wss://nos.lol`, `wss://relay.nostr.band`) to coordinate NAT hole-punching and deliver sealed E2EE fallback messages when devices are behind strict carrier-grade NAT.

### 3. Zero-Knowledge Phone Number Sign-Up & Easy Lookup
- **Optional Phone Handle:** Users can link a phone number (`+880...`, international format normalized locally) during onboarding or later from the **Identity** tab.
- **Privacy-Preserving Directory (`PhoneDirectoryCrypto`):**
  - Public relays never see raw phone numbers or plaintext profiles.
  - Only an irreversible salted SHA-256 lookup tag (`cryndal-dir-<sha256>`) and an AES-256-GCM encrypted Node Card (keyed with a SHA-256 secret derived from the normalized phone number) are published.
  - Friends in another city who know your phone number can enter it in **Find / Connect** to fetch, decrypt, and pair with your node automatically.
- **Direct Tokens & IP Pairing:** Also supports sharing/pasting `cryndal://v2/...` global node tokens, raw `IP:Port` endpoints, and one-tap **Loopback Self-Test**.

### 4. End-to-End Encryption & Security
- **Identity & Key Exchange:** On-device `ECDH P-256` (`secp256r1`) static identity keypair + per-session ephemeral `ECDH P-256` keys.
- **Key Derivation:** `HKDF-SHA256` derives independent 256-bit directional keys for messaging (`txKey` / `rxKey`), file chunks (`fileKey`), and voice frames (`voiceKey`).
- **Authenticated Encryption:** All payloads use `AES-256-GCM` with 12-byte random IVs, 128-bit authentication tags, and domain-separated AAD (`chat`, `file`, `voice`, `mesh_e2ee`).
- **Safety Number Verification:** Deterministic combined SHA-256 fingerprint and 5x5 geometric `CryptographicSigil` to verify peers in person and detect key changes.
- **Local Wipe & Key Rotation:** Rotate identity keys or permanently wipe all local keys, Room databases, and vault files from the **Identity** tab.

### 5. Real-Time Encrypted Voice Calling & Secure File Vault
- **E2EE Voice Calls (`VoiceCallEngine`):** 16 kHz PCM (`20 ms` frames) with Android `AcousticEchoCanceler`, speaker/mute controls, live dual audio waveform visualization, and encrypted UDP/TCP streaming.
- **Chunked Encrypted File Sharing (`VaultScreen`):** Uses Android Photo Picker (`PickVisualMedia`) and Storage Access Framework (`OpenDocument`)—no broad storage permissions—streaming chunked SHA-256 verified, AES-256-GCM encrypted files into an isolated local app vault (`FileProvider`).

---

## Architecture & Project Structure

```text
app/src/main/java/com/cryndal/chat/
├── CryndalApp.kt                     # Application container & repository initialization
├── MainActivity.kt                   # Edge-to-edge Compose host & dynamic/brand theming
├── crypto/
│   ├── CryndalCrypto.kt              # ECDH P-256, HKDF-SHA256, AES-256-GCM, Safety Numbers
│   ├── PhoneDirectoryCrypto.kt       # Phone normalization, salted lookup tags & directory key
│   └── Secp256k1Schnorr.kt           # Pure-Kotlin secp256k1 + BIP-340 Schnorr for Nostr events
├── data/
│   ├── local/
│   │   ├── CryndalDatabase.kt        # Room DB (peers, messages, call logs)
│   │   ├── Daos.kt                   # Reactive Flow DAOs
│   │   ├── Entities.kt               # PeerEntity, MessageEntity, CallLogEntity, TransportMode
│   │   └── NodePreferences.kt        # DataStore preferences & local keypair storage
│   └── repository/
│       └── CryndalRepository.kt      # Unified reactive data & P2P repository
├── p2p/
│   ├── BluetoothMeshEngine.kt        # BLE advertising/scan + insecure RFCOMM mesh sockets
│   ├── WifiDirectMeshEngine.kt       # WifiP2pManager + DNS-SD service discovery
│   ├── DecentralizedRendezvous.kt    # Nostr relay signaling, sealed E2EE text, phone directory
│   ├── StunClient.kt                 # RFC 5389 STUN binding client & NAT detection
│   ├── UpnpPortMapper.kt             # SSDP / UPnP IGD gateway port mapper
│   ├── UdpTunnelTransport.kt         # UDP hole-punching + reliable ARQ & voice packets
│   ├── VoiceCallEngine.kt            # AudioRecord / AudioTrack encrypted voice engine
│   ├── P2pProtocol.kt                # Binary framing & packet types (incl. MESH_ENVELOPE)
│   ├── P2pModels.kt                  # NodeStatus, DiscoveredPeer, CallState, CryndalInviteToken
│   └── P2pNodeManager.kt             # Multi-transport session orchestrator & mesh router
└── ui/
    ├── CryndalAppRoot.kt             # Adaptive NavigationBar / NavigationRail + call overlays
    ├── CryndalViewModel.kt           # StateFlow ViewModel & phone/token/mesh actions
    ├── components/CryndalComponents.kt # Radar canvas, Sigil, Voice waveform, Connect & Verify sheets
    ├── screens/
    │   ├── OnboardingScreen.kt       # Alias & optional phone handle initialization
    │   ├── ChatsScreen.kt            # Conversation list with live transport badges
    │   ├── ChatScreen.kt             # E2EE chat, file sharing, call trigger & mesh/relay fallback
    │   ├── DiscoveryScreen.kt        # Mesh & WAN Radar, radio permissions & peer pairing
    │   ├── VaultScreen.kt            # Encrypted received/sent files vault
    │   ├── CallScreen.kt             # Fullscreen encrypted voice call UI
    │   └── IdentityScreen.kt         # Identity sigil, phone directory, radio toggles & call logs
    └── theme/                        # Material 3 Cryndal color scheme & bundled typography
```

---

## Permissions & Play Policy Compliance

- `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`
- `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT` (API 31+) and legacy `BLUETOOTH` / `BLUETOOTH_ADMIN` (`maxSdkVersion="30"`)
- `NEARBY_WIFI_DEVICES` (`neverForLocation`, API 33+) and `ACCESS_FINE_LOCATION` (`maxSdkVersion="32"`)
- `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `WAKE_LOCK`
- Zero broad media/storage permissions: file picking relies exclusively on `ActivityResultContracts.PickVisualMedia` and `ActivityResultContracts.OpenDocument`.

---

## Build & Unit Tests

- **Compile APK:**
  ```bash
  ./gradlew :app:assembleDebug
  ```
- **Run JVM Cryptography & Protocol Unit Tests:**
  ```bash
  ./gradlew :app:testDebugUnitTest --tests com.cryndal.chat.ExampleUnitTest
  ```
  Unit tests cover ECDH P-256 + AES-256-GCM AAD verification, binary P2P frame/file-chunk serialization, BIP-340 Schnorr signing, RFC 5389 STUN response parsing, and `PhoneDirectoryCrypto` normalization & directory encryption.
