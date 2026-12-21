# autojoin

Tools for handing friends a tiny "download and play" package for a modded server that uses
[AutoModpack](https://modrinth.com/mod/automodpack):

- `cli/packdist.py` builds a **Prism Launcher instance zip** and a **Modrinth `.mrpack`** that contain only
  the loader metadata, AutoModpack, the server's AutoModpack certificate fingerprint (pre-trusted, so players never
  see the "verify fingerprint" screen), a server-list entry, and optionally an auto-join mod, `options.txt`, an icon and
  other files. The actual pack (hundreds of MB) is downloaded by AutoModpack the first time the player joins.
- `mod/` is **p51autojoin** for Forge 1.20.1 and `mod-neoforge/` is the same for NeoForge 1.21.1: a tiny client-only
  mod that joins one server once per launch, after the title screen has loaded. Prism's own "join server on launch" fires before a big pack finishes loading and times out; this
  waits for the title screen, and if the first connection stalls in login (seen on some clients) it cancels and retries
  after 10 s, up to 3 attempts. It never fires again in the same launch, and does nothing on a dedicated server.

## packdist

Python 3.9+, standard library only.

```sh
# 1. Start from the server (reads AutoModpack's addressToSend, the cert fingerprint, loader + MC versions from libraries/):
python3 cli/packdist.py from-server /path/to/server > mypack.json        # or: from-server --pelican <server uuid>
# 2. Edit mypack.json (name, address, extra mods, icon, memory), then:
python3 cli/packdist.py build mypack.json
#   -> dist/<slug>-Prism.zip and dist/<slug>.mrpack, with sizes and sha256
# Fingerprint of a certificate on its own:
python3 cli/packdist.py fingerprint server/automodpack/.private/cert.crt
```

Config keys (paths are relative to the config file):

| key | meaning |
|---|---|
| `name`, `slug` | instance name; file name prefix (defaults to the name) |
| `minecraft`, `loader`, `loader_version` | e.g. `1.20.1`, `forge` / `neoforge` / `fabric` / `quilt`, `47.4.0` |
| `server.address`, `server.name` | `host:port` for the server-list entry (and Prism join-on-launch if enabled) |
| `automodpack.version` | AutoModpack version on Modrinth (default: latest release for that MC + loader); **must match the server** |
| `automodpack.fingerprint` or `automodpack.cert` | the server's fingerprint, or its `automodpack/.private/cert.crt` |
| `automodpack.host` | host the fingerprint is stored under: the host part of the server's `addressToSend` (default: host of `server.address`) |
| `extra_mods` | jars copied into `mods/` (e.g. the p51autojoin jar) |
| `autojoin` | writes the NeoForge p51autojoin trust file from `server` and the fingerprint; `{"skip_unverified_jar_warning": true}` also skips AutoModpack's unverified JAR warning for this server |
| `extra_files` | `{"source": "path/in/.minecraft"}`, e.g. `{"p51autojoin.txt": "config/p51autojoin.txt"}` |
| `options_txt` | shipped as `.minecraft/options.txt`; use the pack's own preset so fresh installs get its keybinds and skip the narrator screen (`onboardAccessibility:false`) |
| `icon` | PNG used as the Prism instance icon and the `.mrpack` icon |
| `prism.folder`, `prism.min_memory_mb`, `prism.max_memory_mb`, `prism.notes` | Prism instance settings |
| `prism.jvm_args` | JVM arguments for the instance, e.g. `-XX:+UseZGC -XX:+ZGenerational` (Distant Horizons asks for a concurrent collector). Prism only; a `.mrpack` can't carry them |
| `prism.join_on_launch` | use Prism's join-on-launch instead of the mod (not recommended for big packs) |
| `prism.lwjgl` | override the LWJGL version Prism needs (mapped automatically for 1.18–1.21) |
| `output_dir`, `cache_dir` | where outputs and downloaded jars go |

`examples/sunlit-valley.json` is the config that produced the Sunlit Valley package.

Notes:
- The auto-join mod exists for **Forge 1.20.1** and **NeoForge 1.21.1**. For other loaders, leave it out of
  `extra_mods` (players click the server-list entry once) or set `prism.join_on_launch`.
- Mods you add to the zip's `mods/` are outside the AutoModpack pack. AutoModpack leaves them alone, but warns about
  non-pack mods; updates to them need a new zip.
- If the server's AutoModpack certificate changes, rebuild: the fingerprint is baked in.
- Server side, AutoModpack should host on its own public port (`bindPort`/`portToSend`) when the game port sits behind
  a hostname router, and the server's `addressToSend` host must be what's in `automodpack.host`.

## p51autojoin

```sh
cd mod
./gradlew build            # needs JDK 17; output: build/libs/p51autojoin-<version>.jar
# or without a local JDK:
docker run --rm -u $(id -u):$(id -g) -e GRADLE_USER_HOME=/work/.gradle-home -v "$PWD":/work -w /work \
  eclipse-temurin:17-jdk ./gradlew --no-daemon build
```

Built from the Forge 1.20.1-47.4.0 MDK (official mappings, reobfuscated to SRG by ForgeGradle). The jar writes
`config/p51autojoin.txt` on first run:

```
enabled=true
name=Society: Sunlit Valley
address=society-sv.p51.nl:25572
```

so the same jar works for any server: ship a `p51autojoin.txt` via `extra_files`.

## p51autojoin for NeoForge 1.21.1

```sh
cd mod-neoforge
./gradlew build            # needs JDK 21; output: build/libs/p51autojoin-neoforge-1.21.1-<version>.jar
```

The same generic jar works for any server. It reads one file, `automodpack/.private/p51autojoin.txt`, next to
AutoModpack's known hosts, which packdist writes when the config has an `autojoin` section:

```
name=My Server
address=play.example.org:25565
fingerprint=<the server's AutoModpack certificate fingerprint>
skip_unverified_jar_warning=true
```

- **Join**: as the Forge mod, once per launch after the title screen, with the same stall retries. A blank `address`
  turns joining off.
- **Certificate check**: when AutoModpack asks the player to confirm a server certificate whose fingerprint is
  `fingerprint`, the mod confirms it for them, and AutoModpack adds it to its known hosts as usual. This works whatever
  host name AutoModpack files the server under, which packdist's pre-filled known hosts entry has to guess.
- **Unverified JAR warning**: AutoModpack warns before every update that brings a jar it can't find on Modrinth or
  CurseForge, which is every build of a pack's own mods. With `skip_unverified_jar_warning=true`, the mod starts
  such an update straight away when the player's AutoModpack known hosts pin the update's host to `fingerprint`.
  AutoModpack only downloads from a host whose certificate matches that pin, so the files come from whoever holds
  that server's key. Any other server still gets the warning.
- **The file only comes from the install package.** AutoModpack writes the files a server sends with a plain
  truncate-and-write, which fails on a read-only file, so the mod makes the file read-only the first time it reads
  it. That is always before the first sync, because a sync needs a join. If the file is still writable once
  AutoModpack has installed a modpack, a server may have written it, so the mod ignores it and logs an error. To
  edit it by hand, clear its read-only flag, edit it, and set the flag again. It is read once per launch.
- **AutoModpack 4.0.6 only.** The bypass reaches into that version's internals, and the mod refuses to load beside any
  other AutoModpack version. Without AutoModpack the mod still joins.
- No file, no effect: the jar does nothing at all without `p51autojoin.txt`.
