<h1 align="center">AlexPack 📦</h1>

<p align="center">
  <a href="https://papermc.io"><img src="https://img.shields.io/badge/Platform-Velocity%20%2F%20Paper%20(26.2)-green.svg" alt="Platform" /></a>
  <a href="https://www.oracle.com/java/"><img src="https://img.shields.io/badge/Java-21%2B-blue.svg" alt="Java Version" /></a>
  <a href="https://papermc.io"><img src="https://img.shields.io/badge/API-Velocity%203.3.0%20%7C%20Paper%2026.2-orange.svg" alt="API" /></a>
  <a href="https://maven.apache.org/"><img src="https://img.shields.io/badge/Build-Maven-blue.svg" alt="Build Tool" /></a>
</p>

<p align="center">
  High-performance dual-platform resource pack merger, real-time folder watcher, smart context-aware delivery resolver, and embedded HTTP server for <b>Velocity</b> proxy and <b>Paper</b> servers (26.2).
</p>

---

## 🚀 Features

- 🧩 **Automated Resource Pack Merger**: Scans and merges multiple texture packs, UI assets, and font mappings into an optimized zip file on the fly with automatic SHA-1 calculation.
- 🎯 **Smart Context-Aware Delivery Resolver**: Automatically serves `http://127.0.0.1:<port>/pack.zip?v=<hash>` to local players connecting from the host machine without requiring any router port-forwarding or external internet routing, LAN IP to local network players, and custom domain (e.g. Cloudflare Tunnel) to external players.
- 🔄 **Cache-Busting Query Parameter**: Appends `?v=<sha1>` to pack delivery URLs to ensure client browsers, CDNs, and Minecraft clients download fresh assets immediately upon every pack change.
- 🌐 **Embedded Multi-Threaded HTTP Server with Auto-Port Fallback**: Multi-threaded HTTP server with `HEAD`/`GET` support and streaming buffers. Automatically probes and falls back to the next available port if port `18888` is already in use.
- ⏱️ **Real-Time Directory Watcher**: Java `WatchService` monitors the `mixer/` folder with debouncing to automatically repackage when files are uploaded or modified. Can be disabled in `config.yml` for manual reload/restart-only workflows.
- 📱 **Cross-Platform Bedrock / Geyser Integration**: Detects Bedrock players connecting through Geyser, dynamically converting Java packs or serving native `.mcpack` files.
- ⚡ **Join Delay & Pack Enforcement**: Customizable delivery tick delay, forced prompt screen, and localized kick messages upon decline or download failure.

---

## 📸 Preview

<p align="center">
  <img src="assets/screenshots/prompt_screen.png" alt="Resource Pack Prompt Screen" width="760" />
</p>
<p align="center">
  <img src="assets/screenshots/status_chat.png" alt="AlexPack Status Output" width="580" />
</p>
<p align="center">
  <img src="assets/screenshots/console_merge.png" alt="Automatic Merger & Live Watcher Console" width="760" />
</p>

---

## 🛡️ Architecture & Proxy Conflict Resolution

AlexPack is organized into two platform editions sharing 1:1 identical core merging and distribution logic:
- **Velocity Edition** (`/Velocity`): Operates at proxy level across the entire network.
- **Paper Edition** (`/Paper`): Operates locally on an individual Paper server (26.2), hosting and altering the pack solely within that server instance.

### ⚠️ Proxy Precedence Rule (Automatic Conflict Guard)

If AlexPack is present **both** on a Velocity proxy and on a connected Paper backend server:
1. **Proxy Rules Take Precedence**: The proxy server retains exclusive control over pack delivery and hosting for all players.
2. **Paper Auto-Disable**: The Paper plugin detects the active proxy via bidirectional plugin messaging (`alexpack:proxy` channel).
3. **Refusal to Load**: Upon receiving the proxy heartbeat (`DELTAPACK_VELOCITY_ACTIVE`), the Paper edition logs a warning, halts its embedded HTTP server and folder watcher, and **refuses to load / disables itself** to prevent duplicate pack distribution and network desync.

---

## 📜 Commands & Permissions

| Command | Subcommands | Description | Permission |
| :--- | :--- | :--- | :--- |
| `/alexpack reload` | `reload` | Reloads `config.yml`, refreshes folder watcher and web server, and triggers a merge | `alexpack.admin` |
| `/alexpack merge` | `merge` | Manually triggers pack merging and broadcasts update to all online players | `alexpack.admin` |
| `/alexpack status` | `status` | Displays HTTP server port, public URL, pack size, hash, and Geyser integration status | `alexpack.admin` |

---

## ⚙️ Configuration (`config.yml`)

The configuration structure is identical across both Velocity and Paper editions:

```yaml
# AlexPack Configuration

# Resource pack hosting
server:
  # Port for the embedded HTTP server (if already in use, automatically falls back to the next free port)
  port: 18888
  # Public URL used by clients to download the resource pack
  public-url: "http://127.0.0.1:18888/pack.zip"

# Options for Java Edition players
java-pack:
  enabled: true
  send-on-join: true
  delay-ticks: 20
  prompt: "&fPlease accept the server resource pack to see all custom models and textures!"
  required: true
  kick-message: "&#FF0000You must accept the server resource pack to play!\n&7Please enable Server Resource Packs in your server list settings."
  kick-message-failed: "&#FF0000Failed to download the resource pack!\n&7Please try again or check your internet connection."

# Options for Bedrock Edition players (GeyserMC)
bedrock-pack:
  enabled: true
  send-on-join: true
  reload-warning: "&a[AlexPack] &fThe server resource pack has been updated! Since you are on Bedrock, please reconnect to see the new textures."

# Automatic monitoring of the mixer folder
watcher:
  # If false, waits for a server restart or a manual /alexpack reload / /alexpack merge
  enabled: true
  debounce-ms: 2000

# Automatic detection of AlexPack on a Velocity proxy (Paper only):
proxy-check:
  disable-if-proxy-detected: true

debug: false
primary-metadata-pack: ""
```

---

## 🔌 Platform Differences

| Feature | Velocity Edition | Paper Edition (26.2) |
| :--- | :--- | :--- |
| **Target Software** | Velocity 3.3.0+ | Paper / Purpur 26.2+ |
| **Plugin Loader** | `@Plugin` annotation & Velocity API | `JavaPlugin` (`plugin.yml`) |
| **Event System** | Velocity Events (`@Subscribe`) | Bukkit Events (`@EventHandler`) |
| **Scope** | Network-wide proxy level | Individual local server |
| **Proxy Conflict** | Sends `DELTAPACK_VELOCITY_ACTIVE` to backends | Automatically disables if proxy is detected |

---

## 🛠️ Building & Requirements

Requires **Java 21+** and **Maven 3.9+**.

To compile both platforms in one reactor pass from the root folder:

```bash
mvn clean package
```

The compiled artifacts are output to:
- **Velocity**: `Velocity/target/AlexPack-Velocity-1.5.0.jar`
- **Paper**: `Paper/target/AlexPack-Paper-1.5.0.jar`
