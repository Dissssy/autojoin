#!/usr/bin/env python3
"""packdist: build a small "download and play" client package for an AutoModpack server.

Outputs a Prism Launcher instance zip and a Modrinth .mrpack that contain only:
  - the mod loader (as launcher metadata, not files),
  - AutoModpack (downloaded from Modrinth, sha512-checked),
  - the server's AutoModpack certificate fingerprint, pre-trusted,
  - a server-list entry,
  - optionally an auto-join mod jar and its trust file, an options.txt, an icon and extra files.
Everything else (the actual pack) is downloaded by AutoModpack on first join.

Standard library only. Python 3.9+.

  packdist.py build pack.json            # build from a config file
  packdist.py fingerprint cert.crt        # print the AutoModpack fingerprint of a certificate
  packdist.py from-server <server dir>    # print a starter config from a server directory

See README.md for the config format.
"""
import argparse
import base64
import hashlib
import io
import json
import os
import re
import struct
import sys
import urllib.parse
import urllib.request
import zipfile

UA = "packdist/1.0 (+https://modrinth.com)"
MODRINTH = "https://api.modrinth.com/v2"

# Prism needs an LWJGL component that matches the Minecraft version.
LWJGL = [("1.21", "3.3.3"), ("1.20.5", "3.3.3"), ("1.20", "3.3.1"), ("1.19", "3.3.1"), ("1.18", "3.2.2")]


def die(msg):
    print(f"packdist: {msg}", file=sys.stderr)
    sys.exit(1)


def http_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)


def http_bytes(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read()


# ---------------------------------------------------------------- fingerprint

def cert_fingerprint(path):
    """AutoModpack's fingerprint: lowercase hex SHA-256 of the certificate's DER bytes."""
    data = open(path, "rb").read()
    m = re.search(rb"-----BEGIN CERTIFICATE-----(.+?)-----END CERTIFICATE-----", data, re.S)
    der = base64.b64decode(b"".join(m.group(1).split())) if m else data
    return hashlib.sha256(der).hexdigest()


# ---------------------------------------------------------------- servers.dat (uncompressed NBT)

def _nbt_str(s):
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b


def servers_dat(entries):
    out = b"\x0a" + _nbt_str("") + b"\x09" + _nbt_str("servers") + b"\x0a" + struct.pack(">i", len(entries))
    for name, ip in entries:
        out += b"\x08" + _nbt_str("name") + _nbt_str(name)
        out += b"\x08" + _nbt_str("ip") + _nbt_str(ip)
        out += b"\x01" + _nbt_str("hidden") + b"\x00"
        out += b"\x00"
    return out + b"\x00"


# ---------------------------------------------------------------- Modrinth

def modrinth_file(project, mc, loader, version=None):
    """Return (filename, url, sha1, sha512, size) of the primary file of a project version."""
    q = urllib.parse.urlencode({"game_versions": json.dumps([mc]), "loaders": json.dumps([loader])})
    versions = http_json(f"{MODRINTH}/project/{project}/version?{q}")
    if version:
        versions = [v for v in versions if v["version_number"] == version]
    else:
        versions = [v for v in versions if v["version_type"] == "release"] or versions
    if not versions:
        die(f"no Modrinth version of {project} for {loader} {mc}" + (f" matching {version}" if version else ""))
    v = versions[0]
    f = next((f for f in v["files"] if f["primary"]), v["files"][0])
    return v["version_number"], f["filename"], f["url"], f["hashes"]["sha1"], f["hashes"]["sha512"], f["size"]


def fetch_verified(url, sha512, cache_dir):
    os.makedirs(cache_dir, exist_ok=True)
    path = os.path.join(cache_dir, sha512[:32])
    if os.path.exists(path):
        data = open(path, "rb").read()
        if hashlib.sha512(data).hexdigest() == sha512:
            return data
    data = http_bytes(url)
    if hashlib.sha512(data).hexdigest() != sha512:
        die(f"sha512 mismatch for {url}")
    open(path, "wb").write(data)
    return data


# ---------------------------------------------------------------- p51autojoin trust file

# Next to AutoModpack's known hosts. The NeoForge p51autojoin mod makes it read-only on first launch, so a
# server can never rewrite it through AutoModpack.
AUTOJOIN_FILE = "automodpack/.private/p51autojoin.txt"


def autojoin_txt(cfg, fingerprint):
    aj, srv = cfg["autojoin"] or {}, cfg["server"]
    skip = bool(aj.get("skip_unverified_jar_warning", False))
    return (
        "# p51autojoin: joins this server once per launch and, if asked, skips AutoModpack's unverified JAR\n"
        "# warning for the server pinned to this fingerprint. Comes only from the install package.\n"
        f"name={srv.get('name', cfg['name'])}\n"
        f"address={srv['address']}\n"
        f"fingerprint={fingerprint}\n"
        f"skip_unverified_jar_warning={'true' if skip else 'false'}\n"
    ).encode()


# ---------------------------------------------------------------- launcher metadata

def lwjgl_for(mc):
    for prefix, ver in LWJGL:
        if mc.startswith(prefix):
            return ver
    die(f"no LWJGL mapping for Minecraft {mc}; set prism.lwjgl in the config")


def mmc_pack(cfg):
    mc, loader, lv = cfg["minecraft"], cfg["loader"], cfg["loader_version"]
    lw = cfg.get("prism", {}).get("lwjgl") or lwjgl_for(mc)
    comps = [
        {"cachedName": "LWJGL 3", "cachedVersion": lw, "cachedVolatile": True, "dependencyOnly": True,
         "uid": "org.lwjgl3", "version": lw},
        {"cachedName": "Minecraft", "cachedVersion": mc, "important": True, "uid": "net.minecraft", "version": mc},
    ]
    if loader == "forge":
        comps.append({"cachedName": "Forge", "cachedVersion": lv, "uid": "net.minecraftforge", "version": lv})
    elif loader == "neoforge":
        comps.append({"cachedName": "NeoForge", "cachedVersion": lv, "uid": "net.neoforged", "version": lv})
    elif loader == "fabric":
        comps.append({"cachedName": "Intermediary Mappings", "cachedVersion": mc, "cachedVolatile": True,
                      "dependencyOnly": True, "uid": "net.fabricmc.intermediary", "version": mc})
        comps.append({"cachedName": "Fabric Loader", "cachedVersion": lv, "uid": "net.fabricmc.fabric-loader", "version": lv})
    elif loader == "quilt":
        comps.append({"cachedName": "Intermediary Mappings", "cachedVersion": mc, "cachedVolatile": True,
                      "dependencyOnly": True, "uid": "net.fabricmc.intermediary", "version": mc})
        comps.append({"cachedName": "Quilt Loader", "cachedVersion": lv, "uid": "org.quiltmc.quilt-loader", "version": lv})
    else:
        die(f"unknown loader {loader}")
    return json.dumps({"components": comps, "formatVersion": 1}, indent=4) + "\n"


def instance_cfg(cfg, icon_key):
    p = cfg.get("prism", {})
    lines = ["[General]", "ConfigVersion=1.2", "InstanceType=OneSix", f"name={cfg['name']}"]
    if icon_key:
        lines.append(f"iconKey={icon_key}")
    if p.get("jvm_args"):
        # Read by Java before any mod loads, so only the launcher can carry them.
        lines += ["OverrideJavaArgs=true", f"JvmArgs={p['jvm_args']}"]
    if p.get("max_memory_mb"):
        lines += ["OverrideMemory=true", f"MinMemAlloc={p.get('min_memory_mb', 1024)}", f"MaxMemAlloc={p['max_memory_mb']}"]
    if p.get("join_on_launch"):
        # Prism's own join-on-launch fires before a big pack finishes loading; an auto-join mod is more reliable.
        lines += ["JoinServerOnLaunch=true", f"JoinServerOnLaunchAddress={cfg['server']['address']}"]
    if p.get("notes"):
        lines.append("notes=" + p["notes"].replace("\n", " "))
    return "\n".join(lines) + "\n"


def mrpack_loader_key(loader):
    return {"forge": "forge", "neoforge": "neoforge", "fabric": "fabric-loader", "quilt": "quilt-loader"}[loader]


# ---------------------------------------------------------------- build

def write_zip(path, files):
    """files: list of (arcname, bytes)."""
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in files:
            z.writestr(zipfile.ZipInfo(name, date_time=(2020, 1, 1, 0, 0, 0)), data, zipfile.ZIP_DEFLATED)


def build(config_path):
    base = os.path.dirname(os.path.abspath(config_path))
    cfg = json.load(open(config_path))
    rel = lambda p: p if os.path.isabs(p) else os.path.join(base, p)
    for k in ("name", "minecraft", "loader", "loader_version", "server"):
        if k not in cfg:
            die(f"config is missing '{k}'")
    srv = cfg["server"]
    am = cfg.get("automodpack", {})
    out_dir = rel(cfg.get("output_dir", "dist"))
    slug = cfg.get("slug") or re.sub(r"[^A-Za-z0-9]+", "-", cfg["name"]).strip("-")
    cache = rel(cfg.get("cache_dir", ".cache"))
    os.makedirs(out_dir, exist_ok=True)

    # fingerprint, keyed by the bare host AutoModpack uses for the pack connection
    fp = am.get("fingerprint") or (cert_fingerprint(rel(am["cert"])) if am.get("cert") else None)
    if not fp:
        die("set automodpack.fingerprint or automodpack.cert")
    fp_host = am.get("host") or srv["address"].rsplit(":", 1)[0]
    known_hosts = json.dumps({"hosts": {fp_host: fp}}, indent=2) + "\n"

    # AutoModpack jar from Modrinth
    ver, fname, url, sha1, sha512, size = modrinth_file("automodpack", cfg["minecraft"], cfg["loader"], am.get("version"))
    am_jar = fetch_verified(url, sha512, cache)
    print(f"AutoModpack {ver}: {fname}")

    mc_files = [  # paths relative to .minecraft
        ("automodpack/.private/automodpack-known-hosts.json", known_hosts.encode()),
        ("servers.dat", servers_dat([(srv.get("name", cfg["name"]), srv["address"])])),
    ]
    extra_mods = []
    for jar in cfg.get("extra_mods", []):
        data = open(rel(jar), "rb").read()
        extra_mods.append((os.path.basename(jar), data))
        mc_files.append(("mods/" + os.path.basename(jar), data))
    if "autojoin" in cfg:
        mc_files.append((AUTOJOIN_FILE, autojoin_txt(cfg, fp)))
    if cfg.get("options_txt"):
        mc_files.append(("options.txt", open(rel(cfg["options_txt"]), "rb").read()))
    for src, dst in (cfg.get("extra_files") or {}).items():
        mc_files.append((dst, open(rel(src), "rb").read()))

    icon_key, icon = None, None
    if cfg.get("icon"):
        icon = open(rel(cfg["icon"]), "rb").read()
        icon_key = re.sub(r"[^a-z0-9_]+", "_", slug.lower())

    # Prism instance zip
    top = cfg.get("prism", {}).get("folder", cfg["name"].replace(":", ""))
    files = [(f"{top}/instance.cfg", instance_cfg(cfg, icon_key).encode()), (f"{top}/mmc-pack.json", mmc_pack(cfg).encode())]
    if icon:
        files.append((f"{top}/{icon_key}.png", icon))
    files.append((f"{top}/.minecraft/mods/{fname}", am_jar))
    files += [(f"{top}/.minecraft/{p}", d) for p, d in mc_files]
    prism_path = os.path.join(out_dir, f"{slug}-Prism.zip")
    write_zip(prism_path, files)

    # .mrpack (AutoModpack referenced by URL, the rest as overrides)
    index = {
        "formatVersion": 1, "game": "minecraft", "versionId": cfg.get("version", "1.0.0"),
        "name": cfg["name"], "summary": cfg.get("summary", f"Installs AutoModpack; the pack downloads from {srv['address']} on first join."),
        "files": [{"path": f"mods/{fname}", "hashes": {"sha1": sha1, "sha512": sha512},
                   "env": {"client": "required", "server": "unsupported"}, "downloads": [url], "fileSize": size}],
        "dependencies": {"minecraft": cfg["minecraft"], mrpack_loader_key(cfg["loader"]): cfg["loader_version"]},
    }
    mr = [("modrinth.index.json", (json.dumps(index, indent=2) + "\n").encode())]
    mr += [(f"overrides/{p}", d) for p, d in mc_files]
    if icon:
        mr.append(("overrides/icon.png", icon))
    mrpack_path = os.path.join(out_dir, f"{slug}.mrpack")
    write_zip(mrpack_path, mr)

    for p in (prism_path, mrpack_path):
        print(f"{p}  {os.path.getsize(p)} bytes  sha256 {hashlib.sha256(open(p, 'rb').read()).hexdigest()}")
    print(f"fingerprint for {fp_host}: {fp}")


# ---------------------------------------------------------------- from-server

def detect_loader(d):
    """(loader, loader_version, minecraft) from the server's installed libraries, best effort."""
    libs = os.path.join(d, "libraries")
    def ls(*p):
        q = os.path.join(libs, *p)
        return sorted(os.listdir(q)) if os.path.isdir(q) else []
    forge = ls("net", "minecraftforge", "forge")          # e.g. 1.20.1-47.4.0
    if forge:
        mc, lv = forge[-1].split("-", 1)
        return "forge", lv, mc
    neo = ls("net", "neoforged", "neoforge")               # e.g. 21.1.259 -> MC 1.21.1
    if neo:
        lv = neo[-1]
        major, minor = lv.split(".")[:2]
        return "neoforge", lv, f"1.{major}" + (f".{minor}" if minor != "0" else "")
    fabric = ls("net", "fabricmc", "fabric-loader")
    inter = ls("net", "fabricmc", "intermediary")
    if fabric:
        return "fabric", fabric[-1], inter[-1] if inter else "CHANGE_ME"
    return "CHANGE_ME", "CHANGE_ME", "CHANGE_ME"


def from_server(server_dir):
    """Print a starter config from a server directory with AutoModpack configured."""
    d = server_dir
    amc = json.load(open(os.path.join(d, "automodpack", "automodpack-server.json")))
    host = amc.get("addressToSend") or "CHANGE_ME"
    cert = os.path.join(d, "automodpack", ".private", "cert.crt")
    port = "25565"
    props = os.path.join(d, "server.properties")
    if os.path.exists(props):
        m = re.search(r"(?m)^server-port=(\d+)", open(props).read())
        port = m.group(1) if m else port
    loader, lv, mc = detect_loader(d)
    am_version = None
    mods = os.path.join(d, "mods")
    for f in sorted(os.listdir(mods)) if os.path.isdir(mods) else []:
        m = re.match(r"automodpack-mc[\d.]+-[a-z]+-(.+)\.jar$", f)
        if m:
            am_version = m.group(1)
    cfg = {
        "name": amc.get("modpackName") or "CHANGE_ME",
        "minecraft": mc, "loader": loader, "loader_version": lv,
        # server-port as the server sees it; if a proxy/router fronts the game port, change this to the public address
        "server": {"address": f"{host}:{port}"},
        "automodpack": {"version": am_version, "host": host,
                        "fingerprint": cert_fingerprint(cert) if os.path.exists(cert) else "CHANGE_ME"},
        "extra_mods": [], "options_txt": None, "icon": None,
        "prism": {"max_memory_mb": 6144, "min_memory_mb": 2048},
        "output_dir": "dist",
    }
    print(json.dumps(cfg, indent=2))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    b = sub.add_parser("build", help="build the Prism zip and .mrpack from a config file")
    b.add_argument("config")
    f = sub.add_parser("fingerprint", help="print the AutoModpack fingerprint of cert.crt")
    f.add_argument("cert")
    s = sub.add_parser("from-server", help="print a starter config from a server directory (or --pelican UUID)")
    s.add_argument("server_dir", nargs="?")
    s.add_argument("--pelican", metavar="UUID", help="read /var/lib/pelican/volumes/UUID")
    a = ap.parse_args()
    if a.cmd == "build":
        build(a.config)
    elif a.cmd == "fingerprint":
        print(cert_fingerprint(a.cert))
    else:
        d = a.server_dir or (f"/var/lib/pelican/volumes/{a.pelican}" if a.pelican else None)
        if not d:
            die("give a server directory or --pelican UUID")
        from_server(d)


if __name__ == "__main__":
    main()
