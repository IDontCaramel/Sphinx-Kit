#!/usr/bin/env python3
"""Exercise the release jar on disposable, localhost-only Fabric 26.4 servers.

Usage: python3 scripts/smoke_server.py --accept-eula [phase ...]

Phases: core density locksmith sentinel upgrade luckperms item-manager towns soulbook lockout totem status release (default: all, in that order).

Requires Java 25+ (JAVA_HOME), Python 3.11+, and network access for the first run, which downloads
the Fabric server launcher, Fabric API and LuckPerms into build/smoke/cache. Every server runs in
offline mode on 127.0.0.1 with generated fixtures, a fixed test seed and fake Discord credentials.
Discord and Mojang traffic is sent to a closed local proxy port, so no live service is contacted.

Minecraft's EULA (https://aka.ms/MinecraftEULA) must be accepted for the test servers to start.
The script never accepts it on its own: pass --accept-eula to confirm you accept it.
"""

import argparse
import gzip
import hashlib
import io
import json
import os
import queue
import re
import shutil
import socket
import sqlite3
import struct
import subprocess
import sys
import threading
import time
import tomllib
import urllib.request
import uuid
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / "build/smoke"
CACHE = WORK / "cache"
PROPS = dict(line.split("=", 1) for line in (ROOT / "gradle.properties").read_text().splitlines()
             if "=" in line and not line.startswith("#"))
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if os.environ.get("JAVA_HOME") else "java"
MOD_JAR = ROOT / f"build/libs/sphinx-kit-{PROPS['version']}.jar"
TESTKIT_JAR = ROOT / f"build/testmod/sk-testkit-{PROPS['version']}.jar"
LUCKPERMS_URL = "https://cdn.modrinth.com/data/Vebnzrzj/versions/PAvmRw2e/LuckPerms-Fabric-5.5.95.jar"
# All HTTP(S) clients in the JVM (JDA, OkHttp, Mojang services) get a proxy on a closed port.
OFFLINE_NETWORK = ["-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1",
                   "-Dhttps.proxyPort=9", "-Dhttp.nonProxyHosts=", "-DsocksProxyHost=127.0.0.1", "-DsocksProxyPort=9"]
SEED = 123
# Test servers never see real credentials: Sentinel reads its bot token from SENTINEL_TOKEN.
TEST_ENV = {k: v for k, v in os.environ.items() if not k.startswith("SENTINEL_")}
RESULTS = []
# Item Manager's category switches in a new settings file.
IM_UNPROTECTED = {"armor": False, "tools": False, "weapons": False, "food": False, "potions": False}
SPLIT_SENTINEL = ROOT / "src/test/resources/fixtures/sentinel-split.toml"
# What /sphinx-kit status shows, in order, for the broken files the phases write.
STATUS_CLEAN = r"config/sphinx-kit/sphinx-kit\.toml: no problems found"
STATUS_ITEM_RULE = (r"config/sphinx-kit/sphinx-kit\.toml · line \d+, column \d+$",
                    r"Item Manager · item-manager\.items\.diamond\.rate must be a number from 0 to 100\.$",
                    r"Last reload failed for Item Manager\. Previous settings remain active\.")
STATUS_INVALID_TOML = (r"config/sphinx-kit/sphinx-kit\.toml · line 2, column 11$", r"Invalid TOML\. No settings were applied\.")


def toml_key(key):
    return key if re.fullmatch(r"[A-Za-z0-9_-]+", key) else json.dumps(key, ensure_ascii=False)


def toml_value(value):
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, (int, float)):
        return repr(value)
    if isinstance(value, str):
        return json.dumps(value, ensure_ascii=False)
    if isinstance(value, list):
        return "[" + ", ".join(toml_value(v) for v in value) + "]"
    raise TypeError(value)


def toml_dump(tables, prefix=()):
    """Writes nested dicts as TOML tables, the way Sphinx Kit lays out sphinx-kit.toml."""
    lines = []
    scalars = {k: v for k, v in tables.items() if not isinstance(v, dict)}
    children = {k: v for k, v in tables.items() if isinstance(v, dict)}
    if prefix and (scalars or not children):
        lines.append("[" + ".".join(toml_key(k) for k in prefix) + "]")
        lines += [f"{toml_key(k)} = {toml_value(v)}" for k, v in scalars.items()]
        lines.append("")
    for key, child in children.items():
        lines.append(toml_dump(child, prefix + (key,)))
    return "\n".join(lines)


def offline_uuid(name):
    digest = bytearray(hashlib.md5(("OfflinePlayer:" + name).encode()).digest())
    digest[6] = (digest[6] & 0x0F) | 0x30
    digest[8] = (digest[8] & 0x3F) | 0x80
    return uuid.UUID(bytes=bytes(digest))


def record(phase, name, ok, detail=""):
    ok = bool(ok)
    RESULTS.append((phase, name, ok, detail))
    print(("PASS" if ok else "FAIL") + f" [{phase}] {name}" + ("" if ok else f": {detail}"), flush=True)
    return ok


def expect(phase, name, ok, detail=""):
    if not record(phase, name, ok, detail):
        raise AssertionError(f"[{phase}] {name}: {detail}")


def download(url, target):
    if not target.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(url, timeout=120) as response, target.open("wb") as output:
            shutil.copyfileobj(response, output)
    return target


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


# --- Servers -------------------------------------------------------------------------------------

class Server:
    """One dedicated server directory. Restarting the same Server keeps its world and config."""

    def __init__(self, name, modules=None, extra_mods=(), testkit=True, fresh=True):
        self.dir = WORK / name
        self.port = free_port()
        self.process = None
        self.lines = []
        self.events = None
        if fresh and self.dir.exists():
            shutil.rmtree(self.dir)
        (self.dir / "mods").mkdir(parents=True, exist_ok=True)
        (self.dir / "config/sphinx-kit").mkdir(parents=True, exist_ok=True)
        for jar in (self.dir / "mods").glob("*.jar"):
            jar.unlink()
        shutil.copy2(MOD_JAR, self.dir / "mods")
        shutil.copy2(CACHE / "fabric-api.jar", self.dir / "mods")
        if testkit:
            shutil.copy2(TESTKIT_JAR, self.dir / "mods")
        for jar in extra_mods:
            shutil.copy2(jar, self.dir / "mods")
        for shared in ("libraries", "server.jar", ".fabric"):
            link = self.dir / shared
            if (CACHE / "launcher" / shared).exists() and not link.exists():
                link.symlink_to(CACHE / "launcher" / shared)
        (self.dir / "eula.txt").write_text("eula=true\n")
        self.write_properties()
        if modules is not None:
            self.modules(**modules)

    def write_properties(self):
        (self.dir / "server.properties").write_text(
            f"server-ip=127.0.0.1\nserver-port={self.port}\nonline-mode=false\nview-distance=2\n"
            f"simulation-distance=2\nspawn-chunk-radius=0\nlevel-seed={SEED}\nmax-tick-time=0\n"
            "network-compression-threshold=-1\nsync-chunk-writes=true\nenforce-secure-profile=false\n")

    def modules(self, locksmith=True, sentinel=True, density=True, item_manager=None, towns=None, soulbook=None, lockout=None, totem=None, legacy=False):
        """Sets each module's enabled switch in sphinx-kit.toml, keeping its other settings.

        legacy=True writes the old switches-only file instead, for upgrade tests. Modules
        left at None are on, and have no switch in that file."""
        switches = {"locksmith": locksmith, "sentinel": sentinel, "density": density, "item-manager": item_manager, "towns": towns, "soulbook": soulbook, "lockout": lockout, "totem": totem}
        if legacy:
            text = "[modules]\n" + "".join(f"{k} = {str(v).lower()}\n" for k, v in switches.items() if v is not None)
            self.settings_file.write_text(text)
            return
        settings = self.settings()
        for module, enabled in switches.items():
            settings.setdefault(module, {})["enabled"] = True if enabled is None else enabled
        self.write_settings(settings)

    @property
    def settings_file(self):
        return self.dir / "config/sphinx-kit/sphinx-kit.toml"

    def settings(self):
        """sphinx-kit.toml as a dict, or empty when there is none."""
        return tomllib.loads(self.settings_file.read_text()) if self.settings_file.exists() else {}

    def write_settings(self, settings):
        self.settings_file.write_text(toml_dump(settings))

    def set_table(self, module, table):
        """Replaces one module's settings, keeping its enabled switch."""
        settings = self.settings()
        enabled = settings.get(module, {}).get("enabled", True)
        settings[module] = {"enabled": enabled, **table}
        self.write_settings(settings)

    def split_files(self):
        """Settings files under config/sphinx-kit other than sphinx-kit.toml and its backups."""
        return sorted(p.name for p in (self.dir / "config/sphinx-kit").glob("*.toml") if p.name != "sphinx-kit.toml")

    def path(self, relative):
        return self.dir / relative

    def start(self, jvm=(), expect_boot=True, env=None):
        self.lines = []
        self.area_ready = False
        self.events = queue.Queue()
        self.process = subprocess.Popen(
            [JAVA, "-Xmx2G", *OFFLINE_NETWORK, *jvm, "-jar", str(CACHE / "fabric-server-launch.jar"), "nogui"],
            cwd=self.dir, env={**TEST_ENV, **(env or {})}, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

        def collect():
            for line in self.process.stdout:
                self.lines.append(line)
                self.events.put(line)
            self.events.put(None)

        threading.Thread(target=collect, daemon=True).start()
        if expect_boot:
            self.wait_for(r"Done \(", 300)
        return self

    def wait_for(self, pattern, timeout=60):
        deadline = time.monotonic() + timeout
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError(f"{self.dir.name}: no line matching {pattern!r}")
            try:
                line = self.events.get(timeout=remaining)
            except queue.Empty:
                raise TimeoutError(f"{self.dir.name}: no line matching {pattern!r}") from None
            if line is None:
                raise RuntimeError(f"{self.dir.name}: server exited before {pattern!r}")
            match = re.search(pattern, line)
            if match:
                return match

    def seen(self, pattern, timeout=60):
        """Waits until any line logged so far matches, whatever was waited for before."""
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if any(re.search(pattern, line) for line in list(self.lines)):
                return True
            time.sleep(0.2)
        return False

    def send(self, command):
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def cmd(self, command, pattern, timeout=60):
        self.send(command)
        return self.wait_for(pattern, timeout)

    def status(self, *patterns, timeout=60):
        """Runs /sphinx-kit status and waits for lines matching each pattern, in order. Returns the reply's lines."""
        start = len(self.lines)
        self.send("sphinx-kit status")
        for pattern in patterns:
            self.wait_for(pattern, timeout)
        time.sleep(1)
        return self.lines[start:]

    def prepare_area(self, timeout=60):
        """Force-loads the Item Manager scenario area and waits until its entities tick."""
        deadline = time.time() + timeout
        while True:
            start = len(self.lines)
            self.send("sktest im-prepare")
            self.wait_for(r"SKTEST DONE im-prepare failures=", timeout)
            if not any("SKTEST FAIL" in line for line in self.lines[start:]):
                self.area_ready = True
                return
            if time.time() > deadline:
                raise AssertionError("the Item Manager scenario area never became entity-ticking")
            time.sleep(0.5)

    def testkit(self, phase, scenario, timeout=180):
        if scenario.startswith("im-") and not self.area_ready:
            self.prepare_area()
        start = len(self.lines)
        self.send(f"sktest {scenario}")
        self.wait_for(rf"SKTEST DONE {scenario} failures=", timeout)
        output = self.lines[start:]
        for line in output:
            match = re.search(r"SKTEST (PASS|FAIL) (.*)", line)
            if match:
                record(phase, match.group(2), match.group(1) == "PASS", match.group(2))
        if any("SKTEST FAIL" in line for line in output):
            raise AssertionError(f"[{phase}] testkit scenario {scenario} failed")
        return output

    def stop(self, timeout=120):
        self.send("stop")
        try:
            self.process.wait(timeout=timeout)
        finally:
            if self.process.poll() is None:
                self.process.kill()
                self.process.wait()
        self.save_log()
        return self.process.returncode

    def wait_exit(self, timeout=180):
        try:
            self.process.wait(timeout=timeout)
        finally:
            if self.process.poll() is None:
                self.process.kill()
                self.process.wait()
        time.sleep(0.5)
        self.save_log()
        return self.process.returncode

    def save_log(self):
        logs = WORK / "logs"
        logs.mkdir(parents=True, exist_ok=True)
        index = len(list(logs.glob(f"{self.dir.name}-*.log")))
        (logs / f"{self.dir.name}-{index + 1}.log").write_text(self.log)

    @property
    def log(self):
        return "".join(self.lines)

    def clean_shutdown(self, phase, label):
        code = self.stop()
        expect(phase, f"{label}: clean shutdown", code == 0, f"exit code {code}")
        errors = [line for line in self.lines if re.search(
            r"Mixin apply.*failed|Exception generating|Failed to load registries|overlay failed|"
            r"Encountered an unexpected exception|did not finish in time", line)]
        expect(phase, f"{label}: no errors in log", not errors, "".join(errors[:5]))


def prepare_cache():
    CACHE.mkdir(parents=True, exist_ok=True)
    api = PROPS["fabric_api_version"]
    download(f"https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/{api}/fabric-api-{api}.jar",
             CACHE / "fabric-api.jar")
    download(f"https://meta.fabricmc.net/v2/versions/loader/{PROPS['minecraft_version']}/{PROPS['loader_version']}/1.1.2/server/jar",
             CACHE / "fabric-server-launch.jar")
    download(LUCKPERMS_URL, CACHE / "LuckPerms-Fabric.jar")
    launcher = CACHE / "launcher"
    if not (launcher / "server.jar").exists():
        # One empty boot downloads the vanilla server and libraries that every test server shares.
        launcher.mkdir(parents=True, exist_ok=True)
        (launcher / "eula.txt").write_text("eula=true\n")
        (launcher / "server.properties").write_text(f"server-port={free_port()}\nserver-ip=127.0.0.1\nonline-mode=false\n")
        process = subprocess.Popen([JAVA, "-jar", str(CACHE / "fabric-server-launch.jar"), "nogui"], cwd=launcher,
                                   stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        for line in process.stdout:
            if "Done (" in line:
                process.stdin.write("stop\n")
                process.stdin.flush()
        process.wait()
        for leftover in ("world", "logs", "mods", "config", "eula.txt", "server.properties", "usercache.json",
                         "banned-players.json", "banned-ips.json", "ops.json", "whitelist.json"):
            target = launcher / leftover
            if target.is_dir():
                shutil.rmtree(target)
            elif target.exists():
                target.unlink()


# --- Fixtures ------------------------------------------------------------------------------------

def nbt_payload(value):
    """Encodes a Python value as (tag id, payload). Ints are Int, ('long', n) Long, ('bool', b) Byte."""
    if isinstance(value, tuple) and value[0] == "long":
        return 4, struct.pack(">q", value[1])
    if isinstance(value, tuple) and value[0] == "bool":
        return 1, struct.pack(">b", 1 if value[1] else 0)
    if isinstance(value, tuple) and value[0] == "intarray":
        return 11, struct.pack(">i", len(value[1])) + b"".join(struct.pack(">i", v) for v in value[1])
    if isinstance(value, int):
        return 3, struct.pack(">i", value)
    if isinstance(value, str):
        raw = value.encode()
        return 8, struct.pack(">H", len(raw)) + raw
    if isinstance(value, list):
        items = [nbt_payload(v) for v in value]
        kind = items[0][0] if items else 0
        return 9, struct.pack(">bi", kind, len(items)) + b"".join(p for _, p in items)
    if isinstance(value, dict):
        out = b""
        for key, child in value.items():
            kind, payload = nbt_payload(child)
            raw = key.encode()
            out += struct.pack(">bH", kind, len(raw)) + raw + payload
        return 10, out + b"\x00"
    raise TypeError(value)


def write_nbt(path, value):
    _, payload = nbt_payload(value)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(gzip.compress(b"\x0a\x00\x00" + payload))


def read_nbt(path):
    data = io.BytesIO(gzip.decompress(Path(path).read_bytes()))

    def read(kind):
        if kind == 1: return struct.unpack(">b", data.read(1))[0]
        if kind == 2: return struct.unpack(">h", data.read(2))[0]
        if kind == 3: return struct.unpack(">i", data.read(4))[0]
        if kind == 4: return struct.unpack(">q", data.read(8))[0]
        if kind == 5: return struct.unpack(">f", data.read(4))[0]
        if kind == 6: return struct.unpack(">d", data.read(8))[0]
        if kind == 8:
            (length,) = struct.unpack(">H", data.read(2))
            return data.read(length).decode()
        if kind == 9:
            child, length = struct.unpack(">bi", data.read(5))
            return [read(child) for _ in range(length)]
        if kind == 10:
            out = {}
            while True:
                (child,) = struct.unpack(">b", data.read(1))
                if child == 0:
                    return out
                (length,) = struct.unpack(">H", data.read(2))
                name = data.read(length).decode()
                out[name] = read(child)
        if kind == 11:
            (length,) = struct.unpack(">i", data.read(4))
            return list(struct.unpack(f">{length}i", data.read(4 * length)))
        if kind == 12:
            (length,) = struct.unpack(">i", data.read(4))
            return list(struct.unpack(f">{length}q", data.read(8 * length)))
        if kind == 7:
            (length,) = struct.unpack(">i", data.read(4))
            return data.read(length)
        raise ValueError(kind)

    data.read(3)
    return read(10)


def pack_pos(x, y, z):
    value = ((x & 0x3FFFFFF) << 38) | ((z & 0x3FFFFFF) << 12) | (y & 0xFFF)
    return value - (1 << 64) if value >= 1 << 63 else value


def uuid_ints(value):
    return list(struct.unpack(">4i", value.bytes))


def legacy_data_version():
    """The world data version of Minecraft 26.3, which standalone Locksmith wrote its files with."""
    jar = Path.home() / ".gradle/caches/fabric-loom/26.3/minecraft-server.jar"
    if jar.exists():
        with zipfile.ZipFile(jar) as archive:
            return json.loads(archive.read("version.json"))["world_version"]
    return 5000


def write_legacy_locksmith(world):
    owner = offline_uuid("Owner")
    shops = [
        {"World": "minecraft:overworld", "Pos": ("long", pack_pos(10, 70, 10)), "Owner": ("intarray", uuid_ints(owner)),
         "PriceItem": "minecraft:diamond", "PriceAmount": 4},
        {"World": "minecraft:the_nether", "Pos": ("long", pack_pos(-5, 40, 8)), "Owner": ("intarray", uuid_ints(owner)),
         "PriceItem": "minecraft:gold_ingot", "PriceAmount": 64},
        # A record naming an item from a mod that was removed. It must survive untouched.
        {"World": "minecraft:overworld", "Pos": ("long", pack_pos(12, 70, 10)), "Owner": ("intarray", uuid_ints(owner)),
         "PriceItem": "removedmod:coin", "PriceAmount": 3},
    ]
    version = legacy_data_version()
    write_nbt(world / "data/locksmith/shops.dat", {"data": {"Shops": shops}, "DataVersion": version})
    regions = [{"Name": "market", "World": "minecraft:overworld", "MinPos": ("long", pack_pos(-50, -64, -50)),
                "MaxPos": ("long", pack_pos(50, 320, 50))}]
    write_nbt(world / "data/locksmith/regions.dat",
              {"data": {"Enforced": ("bool", False), "SpawnRadius": 42, "Regions": regions}, "DataVersion": version})


SENTINEL_SCHEMA = [
    """CREATE TABLE links (discord_id TEXT PRIMARY KEY, uuid TEXT NOT NULL UNIQUE, name TEXT NOT NULL,
       linked_at INTEGER NOT NULL)""",
    """CREATE TABLE bans (uuid TEXT PRIMARY KEY, name TEXT NOT NULL, discord_id TEXT, created_at INTEGER NOT NULL,
       expires_at INTEGER NOT NULL, reason TEXT NOT NULL, staff TEXT NOT NULL, lifted INTEGER NOT NULL DEFAULT 0,
       banned_role_id TEXT)""",
    "PRAGMA user_version = 2",
]


def write_sentinel_fixture(server):
    """Sentinel 1.0 data: one linked account, one active ban, one ban that ran out while the server was off."""
    now_ms = int(time.time()) * 1000
    db_path = server.path("config/sentinel/sentinel.db")
    db_path.parent.mkdir(parents=True, exist_ok=True)
    with sqlite3.connect(db_path) as db:
        for statement in SENTINEL_SCHEMA:
            db.execute(statement)
        db.execute("INSERT INTO links VALUES (?, ?, ?, ?)", ("111111111111111111", str(offline_uuid("Steve")), "Steve", now_ms))
        db.execute("INSERT INTO bans VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                   (str(offline_uuid("Alex")), "Alex", None, now_ms - 1000, now_ms + 30 * 86400_000, "griefing", "Server", 0, None))
        db.execute("INSERT INTO bans VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                   (str(offline_uuid("Old")), "Old", None, now_ms - 3 * 86400_000, now_ms - 86400_000, "spam", "Server", 0, None))

    def fmt(ms):
        return time.strftime("%Y-%m-%d %H:%M:%S +0000", time.gmtime(ms / 1000))

    server.path("banned-players.json").write_text(json.dumps([
        {"uuid": str(offline_uuid("Alex")), "name": "Alex", "created": fmt(now_ms - 1000), "source": "Server",
         "expires": fmt(now_ms + 30 * 86400_000), "reason": "griefing"},
        {"uuid": str(offline_uuid("Old")), "name": "Old", "created": fmt(now_ms - 3 * 86400_000), "source": "Server",
         "expires": fmt(now_ms - 86400_000), "reason": "spam"},
    ], indent=2))
    write_usercache(server, ["Steve", "Alex", "Old", "Pat", "Owner", "Buyer", "VanillaBot"])


def write_usercache(server, names):
    expires = time.strftime("%Y-%m-%d %H:%M:%S +0000", time.gmtime(time.time() + 30 * 86400))
    server.path("usercache.json").write_text(json.dumps(
        [{"name": n, "uuid": str(offline_uuid(n)), "expiresOn": expires} for n in names]))


def sentinel_settings(guild="123456789012345678", bans=True):
    """Sentinel's table in sphinx-kit.toml with fake credentials. The network to Discord is blocked."""
    return {"discord": {"enabled": True, "token": "sphinx-kit-smoke-test-token", "guild_id": guild},
            "whitelist": {"enabled": True, "channel_id": "223456789012345678"},
            "bans": {"enabled": bans, "log_channel_id": "323456789012345678", "banned_role_id": "423456789012345678",
                     "max_days": 30, "expiry_check_interval": 5, "timezone": "UTC"},
            "permissions": {"sban_level": 3, "reload_level": 4}}


def sentinel_config(guild="123456789012345678", bans=True, extra=""):
    """The split sentinel.toml of Sphinx Kit before the combined file, for upgrade tests. Fake credentials."""
    return f"""[discord]
token = "sphinx-kit-smoke-test-token"
guild_id = "{guild}"

[whitelist]
channel_id = "223456789012345678"

[bans]
log_channel_id = "323456789012345678"
banned_role_id = "423456789012345678"
max_days = 30
expiry_check_interval = 5
timezone = "UTC"

[permissions]
sban_level = 3
reload_level = 4

[features]
discord = true
whitelist = true
bans = {str(bans).lower()}
{extra}"""


def db_rows(server, table):
    with sqlite3.connect(server.path("config/sentinel/sentinel.db")) as db:
        return db.execute(f"SELECT * FROM {table} ORDER BY name").fetchall()


# --- A vanilla client ------------------------------------------------------------------------------

PROTOCOL = 778  # Minecraft 26.4, from version.json in the server jar


def varint(value):
    out = b""
    value &= 0xFFFFFFFF
    while True:
        byte = value & 0x7F
        value >>= 7
        out += bytes([byte | (0x80 if value else 0)])
        if not value:
            return out


def mc_string(text):
    raw = text.encode()
    return varint(len(raw)) + raw


class Packets:
    def __init__(self, sock):
        self.sock = sock

    def read_exact(self, n):
        data = b""
        while len(data) < n:
            chunk = self.sock.recv(n - len(data))
            if not chunk:
                raise ConnectionError("server closed the connection")
            data += chunk
        return data

    def read_varint_stream(self):
        value = shift = 0
        while True:
            byte = self.read_exact(1)[0]
            value |= (byte & 0x7F) << shift
            shift += 7
            if not byte & 0x80:
                return value

    def read(self):
        length = self.read_varint_stream()
        body = io.BytesIO(self.read_exact(length))
        return read_varint(body), body

    def send(self, packet_id, payload=b""):
        body = varint(packet_id) + payload
        self.sock.sendall(varint(len(body)) + body)


def read_varint(stream):
    value = shift = 0
    while True:
        byte = stream.read(1)[0]
        value |= (byte & 0x7F) << shift
        shift += 7
        if not byte & 0x80:
            return value


def read_string(stream):
    return stream.read(read_varint(stream)).decode()


def vanilla_connect(sock, port, name):
    """Logs in like an unmodified client: no Fabric channels, no mod registries. Returns the connection in play state."""
    conn = Packets(sock)
    conn.send(0x00, varint(PROTOCOL) + mc_string("127.0.0.1") + struct.pack(">H", port) + varint(2))
    conn.send(0x00, mc_string(name) + offline_uuid(name).bytes)
    while True:  # login
        packet_id, body = conn.read()
        if packet_id == 0x00:
            raise ConnectionError("login refused: " + body.read().decode(errors="replace"))
        if packet_id == 0x02:
            conn.send(0x03)
            break
        if packet_id == 0x04:  # custom query: answer that a vanilla client does not understand it
            conn.send(0x02, varint(read_varint(body)) + b"\x00")
        elif packet_id == 0x06:
            conn.send(0x05)
    while True:  # configuration
        packet_id, body = conn.read()
        if packet_id == 0x02:
            raise ConnectionError("configuration refused: " + body.read().decode(errors="replace"))
        if packet_id == 0x0F:  # select known packs: report the same vanilla packs back
            count = read_varint(body)
            packs = [(read_string(body), read_string(body), read_string(body)) for _ in range(count)]
            conn.send(0x07, varint(len(packs)) + b"".join(mc_string(a) + mc_string(b) + mc_string(c) for a, b, c in packs))
        elif packet_id == 0x04:
            conn.send(0x04, body.read(8))
        elif packet_id == 0x05:
            conn.send(0x05, body.read(4))
        elif packet_id == 0x14:
            conn.send(0x09)
        elif packet_id == 0x03:
            conn.send(0x03)
            break
    return conn


def vanilla_join(port, name, online=None):
    """Joins like an unmodified client: no Fabric channels, no mod registries. Returns once in play state,
    after running online(connection) while still connected."""
    with socket.create_connection(("127.0.0.1", port), timeout=30) as sock:
        conn = vanilla_connect(sock, port, name)
        while True:  # play
            packet_id, body = conn.read()
            if packet_id == 33:
                raise ConnectionError("kicked: " + body.read().decode(errors="replace"))
            if packet_id == 51:
                if online:
                    online(conn)
                return True
            if packet_id == 46:
                conn.send(28, body.read(8))


class Client:
    """An unmodified client that stays connected as a player, standing where the server puts it."""

    def __init__(self, server, name):
        self.name = name
        self.item_updates = []  # (seconds, hidden) of every entity data packet that carries a soulbook
        self.air = []  # every air count the server sent for this player, which the client draws as bubbles
        self.totem_cooldowns = []  # the ticks in every totem cooldown the server sent, 0 to clear it
        self.leaving = False
        self.sock = socket.create_connection(("127.0.0.1", server.port), timeout=60)
        self.conn = vanilla_connect(self.sock, server.port, name)
        self.thread = threading.Thread(target=self.run, daemon=True)
        self.thread.start()
        server.wait_for(rf"{name} joined the game", 60)

    def run(self):
        try:
            while True:
                packet_id, body = self.conn.read()
                if packet_id == 33:
                    raise ConnectionError("kicked: " + body.read().decode(errors="replace"))
                if packet_id == 51:
                    self.entity = struct.unpack(">i", body.read(4))[0]
                if packet_id in (51, 85):  # joined or respawned: report the world as loaded
                    self.conn.send(44)
                elif packet_id == 46:
                    self.conn.send(28, body.read(8))
                elif packet_id == 74:
                    # Accept the teleport where it puts us: id, position, (velocity), rotation.
                    teleport, position, _, rotation = read_varint(body), body.read(24), body.read(24), body.read(8)
                    self.conn.send(0, varint(teleport) + position + rotation)
                elif packet_id == 12:
                    self.conn.send(11, struct.pack(">f", 20.0))
                elif packet_id == 102:
                    entity, data = read_varint(body), body.read()
                    if b"soulbook" in data.lower():
                        self.item_updates.append((time.monotonic(), b"minecraft:air" in data))
                    if entity == self.entity:
                        # Fields come in order: 0 holds the shared flags as a byte, 1 the air as a varint.
                        fields = io.BytesIO(data[3:] if data[0] == 0 else data)
                        if fields.read(2) == b"\x01\x01":
                            self.air.append(read_varint(fields))
                else:
                    # A cooldown packet is the item's cooldown group followed by the ticks.
                    data, totem = body.read(), mc_string("minecraft:totem_of_undying")
                    if data.startswith(totem):
                        self.totem_cooldowns.append(read_varint(io.BytesIO(data[len(totem):])))
        except OSError as e:
            if not self.leaving and "server_shutdown" not in str(e):
                print(f"{self.name} lost its connection: {e!r}", flush=True)

    def sign_book(self, title):
        """Signs the book in the first hotbar slot."""
        self.conn.send(24, varint(0) + varint(1) + mc_string("Some words") + b"\x01" + mc_string(title))

    def respawn(self):
        self.conn.send(12, varint(0))

    def leave(self, server):
        self.leaving = True
        self.sock.shutdown(socket.SHUT_RDWR)
        self.thread.join(30)
        self.sock.close()
        server.wait_for(rf"{self.name} left the game", 60)


# --- Phases --------------------------------------------------------------------------------------

def phase_core():
    phase = "core"
    fresh = Server("core-fresh", modules=None, testkit=False)
    shutil.rmtree(fresh.path("config/sphinx-kit"))
    fresh.start()
    generated = fresh.settings_file.read_text()
    (WORK / "generated-sphinx-kit.toml").write_text(generated)
    settings = fresh.settings()
    expect(phase, "a fresh install generates one file with every module on",
           [m for m in settings] == ["locksmith", "sentinel", "density", "item-manager", "towns", "soulbook", "lockout", "totem"]
           and all(settings[m]["enabled"] for m in settings), str(settings))
    expect(phase, "the generated file holds every current setting and no comments",
           "#" not in generated and settings["locksmith"]["default_spawn_radius"] == 100
           and len(settings["sentinel"]["whitelist"]) == 9 and len(settings["sentinel"]["bans"]) == 9
           and settings["sentinel"]["bans"]["log_message"] == "{user}\nBan ends: {ends}\nReason: {reason}"
           and settings["density"] == {"enabled": True, "ores": {}}
           and settings["item-manager"] == {"enabled": True, "count_bundle_contents": True, "count_shulker_contents": True, "protect": IM_UNPROTECTED}
           and settings["towns"] == {"enabled": True, "min_players": 3, "max_players": 10}
           and settings["soulbook"] == {"enabled": True} and settings["lockout"] == {"enabled": True}
           and settings["totem"] == {"enabled": True, "cooldown_seconds": 30}, generated)
    expect(phase, "a fresh install writes no other settings files", fresh.split_files() == [], str(fresh.split_files()))
    fresh.clean_shutdown(phase, "fresh install")

    server = Server("core", modules=dict(locksmith=False, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)).start()
    expect(phase, "every module reports disabled at startup",
           all(re.search(rf"Module {m} is disabled", server.log) for m in ("locksmith", "sentinel", "density", "item-manager", "towns", "soulbook", "lockout", "totem")))
    for module in ("locksmith", "sentinel", "density", "item-manager", "towns", "soulbook", "lockout", "totem"):
        server.cmd("sphinx-kit modules", rf"{module}: disabled")
    record(phase, "/sphinx-kit modules lists disabled modules", True)
    server.cmd("sphinx-kit", r"Sphinx Kit " + re.escape(PROPS["version"]))
    server.cmd("sphinx-kit status", r"density: disabled")
    for command in ("ls sell 1 minecraft:dirt", "ayd list", "sban Steve 1 test", "sentinel reload", "im rates diamond 2", "town create x Steve", "town stats", "lockout logs", "totem cooldown"):
        server.cmd(command, r"Unknown or incomplete command|Incorrect argument")
    record(phase, "disabled modules register no commands", True)
    expect(phase, "density leaves world generation alone", "ore families" not in server.log)
    expect(phase, "sentinel creates no database when disabled", not server.path("config/sentinel/sentinel.db").exists())
    expect(phase, "disabled modules write no settings files", server.split_files() == [], str(server.split_files()))

    # A change to the module switches waits for a restart.
    server.modules(locksmith=True, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)
    server.cmd("sphinx-kit reload", r"sphinx-kit.toml: ok")
    server.cmd("sphinx-kit modules", r"locksmith: disabled \(enabled after restart\)")
    record(phase, "switch changes are reported as pending restart", True)
    server.settings_file.write_text("[locksmith]\nenabled = maybe\n")
    server.cmd("sphinx-kit reload", r"config/sphinx-kit/sphinx-kit\.toml · line 2, column 11: Invalid TOML\.")
    server.wait_for(r"No settings were applied\.")
    server.status(*STATUS_INVALID_TOML)
    server.cmd("sphinx-kit modules", r"locksmith: disabled \(enabled after restart\)")
    record(phase, "invalid sphinx-kit.toml on reload keeps the last valid settings", True)
    server.testkit(phase, "touch")
    server.clean_shutdown(phase, "all modules off")
    expect(phase, "switched-off Locksmith writes no world data", not server.path("world/data/locksmith").exists())

    for name, text, pattern in (
            ("unknown module", "[modules]\nshops = true\n",
             r"Sphinx Kit cannot start: config/sphinx-kit/sphinx-kit\.toml · line 2, column 9: modules\.shops is not a Sphinx Kit module"),
            ("malformed root", "[locksmith]\nenabled = true\n\n[sentinel.discord]\ntoken = \"fake-secret-in-a-broken-file\n",
             r"Sphinx Kit cannot start: config/sphinx-kit/sphinx-kit\.toml · line 5, column \d+: Invalid TOML\. Fix the file"),
            ("mixed layout", "[modules]\nlocksmith = true\n\n[density]\nenabled = true\n",
             r"Sphinx Kit cannot start: config/sphinx-kit/sphinx-kit\.toml · line 1, column 1: modules is the old switch table and cannot be mixed"),
            ("unclear switch", "[locksmith]\nenabled = \"yes\"\n",
             r"Sphinx Kit cannot start: config/sphinx-kit/sphinx-kit\.toml · line 2, column 11: Locksmith · locksmith\.enabled must be true or false")):
        bad = Server("core-invalid", modules=None)
        bad.settings_file.write_text(text)
        bad.start(expect_boot=False)
        code = bad.wait_exit()
        # The launcher logs the failed entrypoint and exits with 0, so check that the server never finished starting.
        expect(phase, f"{name} in sphinx-kit.toml stops startup with its location",
               "Done (" not in bad.log and re.search(pattern, bad.log) is not None, f"exit {code}")
        expect(phase, f"{name}: the file is left as it was and no secret is logged",
               bad.settings_file.read_text() == text and "fake-secret" not in bad.log)


def ore_count(server):
    output = server.testkit("density", "ores", timeout=600)
    match = next(re.search(r"diamond=(\d+)", line) for line in output if "SKTEST ORES" in line)
    return int(match.group(1))


def ores(server):
    return server.settings()["density"].get("ores", {})


def phase_density():
    phase = "density"
    counts = {}

    vanilla = Server("density", modules=dict(locksmith=False, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)).start()
    counts["disabled"] = ore_count(vanilla)
    vanilla.clean_shutdown(phase, "density disabled")

    server = Server("density", modules=dict(locksmith=False, sentinel=False, density=True, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False))
    server.start()
    expect(phase, "default config generates no overrides",
           re.search(r"discovered [1-9]\d* ore families and generated 0 placed feature overrides", server.log))
    counts["default"] = ore_count(server)
    server.cmd("ayd list", r"no ore density overrides are configured")
    server.clean_shutdown(phase, "density default")

    shutil.rmtree(server.path("world"))
    server.set_table("density", {"ores": {"minecraft:diamond_ore": 0.0, "minecraft:deepslate_diamond_ore": 0.0}})
    server.start()
    expect(phase, "zero multiplier generates overrides",
           re.search(r"discovered [1-9]\d* ore families and generated [1-9]\d* placed feature overrides", server.log))
    counts["zero"] = ore_count(server)
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.0")
    server.cmd("ayd set minecraft:diamond_ore 0.5", r"Configuration saved")
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.0 -> 0\.5")
    server.cmd("sphinx-kit status", r"1 ore families change after a restart")
    record(phase, "/ayd and /sphinx-kit status report the pending change", True)
    expect(phase, "/ayd set writes the whole family", ores(server) ==
           {"minecraft:diamond_ore": 0.5, "minecraft:deepslate_diamond_ore": 0.5}, str(ores(server)))
    server.clean_shutdown(phase, "density zero")

    shutil.rmtree(server.path("world"))
    server.start()
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.5")
    record(phase, "restart applies the pending multiplier", True)
    counts["reduced"] = ore_count(server)
    server.cmd("ayd set minecraft:diamond_ore NaN", r"multiplier must be a finite number")
    valid = server.settings_file.read_text()
    server.set_table("density", {"ores": {"minecraft:diamond_ore": "lots"}})
    invalid = server.settings_file.read_text()
    server.cmd("sphinx-kit reload", r'density: are-you-dense \(ayd\) · density\.ores\."minecraft:diamond_ore" must be a number from 0 to 10\. Kept the previous settings\.')
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.5")
    record(phase, "invalid density settings on reload keep the last valid settings", True)
    server.cmd("ayd reset all", r"could not save ore density config: the are-you-dense \(ayd\) settings in config/sphinx-kit/sphinx-kit\.toml changed since they were applied; run /sphinx-kit reload first")
    expect(phase, "/ayd refuses to overwrite an unapplied edit", server.settings_file.read_text() == invalid)
    server.settings_file.write_text(valid)
    server.cmd("sphinx-kit reload", r"density: ok")
    server.cmd("ayd reset all", r"reset all ore overrides")
    expect(phase, "reset all clears the multipliers", ores(server) == {}, str(ores(server)))
    server.clean_shutdown(phase, "density reduced")

    shutil.rmtree(server.path("world"))
    server.set_table("density", {"ores": {"minecraft:diamond_ore": 2.5, "minecraft:deepslate_diamond_ore": 2.5}})
    server.start()
    server.cmd("ayd list", r"deepslate_diamond_ore = 2\.5")
    counts["increased"] = ore_count(server)
    server.clean_shutdown(phase, "density increased")

    print(f"diamond ore in 64 fresh chunks: {counts}", flush=True)
    (WORK / "density-counts.json").write_text(json.dumps(counts, indent=2))
    base = counts["disabled"]
    expect(phase, "default multiplier matches vanilla exactly", counts["default"] == base, str(counts))
    expect(phase, "zero multiplier places no diamond ore", counts["zero"] == 0, str(counts))
    expect(phase, "0.5 places roughly half", 0.3 * base < counts["reduced"] < 0.7 * base, str(counts))
    expect(phase, "2.5 places roughly 2.5 times as much", 1.9 * base < counts["increased"] < 3.1 * base, str(counts))

    vanilla_again = Server("density", modules=dict(locksmith=False, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)).start()
    counts["disabled_after"] = ore_count(vanilla_again)
    vanilla_again.clean_shutdown(phase, "density disabled again")
    expect(phase, "disabling density restores vanilla generation", counts["disabled_after"] == base, str(counts))


def phase_locksmith():
    phase = "locksmith"
    server = Server("locksmith", modules=dict(locksmith=True, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False))
    write_usercache(server, ["Owner", "Buyer"])
    server.start()
    server.cmd("sphinx-kit status", r"spawn radius: 100")
    expect(phase, "Locksmith starts with its defaults and writes no locksmith.toml", server.split_files() == [])
    server.testkit(phase, "create")
    server.testkit(phase, "purchase")
    server.cmd("sphinx-kit status", r"shops: 2")
    server.cmd("ls region list", r"Region enforcement: true")
    server.clean_shutdown(phase, "locksmith alone")

    server.start()
    server.testkit(phase, "persisted")
    server.testkit(phase, "regions")
    server.testkit(phase, "legacyitem")
    server.cmd("ls region spawnradius 64", r"Spawn radius set to 64")
    server.cmd("ls region enforce false", r"Region enforcement set to false")
    server.set_table("locksmith", {"default_spawn_radius": -5})
    server.cmd("sphinx-kit reload", r"locksmith: Locksmith · locksmith\.default_spawn_radius must be a whole number of at least 0\. Kept the previous settings\.")
    record(phase, "invalid Locksmith settings on reload keep the last valid settings", True)
    server.set_table("locksmith", {"default_spawn_radius": 100})
    server.clean_shutdown(phase, "locksmith restart")

    server.modules(locksmith=False, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)
    server.start()
    server.testkit(phase, "disabled")
    server.clean_shutdown(phase, "locksmith disabled")

    # A Locksmith that fails to start must still keep shop chests closed.
    server.modules(locksmith=True, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)
    server.set_table("locksmith", {"default_spawn_radius": -1})
    server.start()
    server.cmd("sphinx-kit modules", r"locksmith: failed")
    server.testkit(phase, "protected")
    server.set_table("locksmith", {"default_spawn_radius": 100})
    server.clean_shutdown(phase, "locksmith failed to start")

    server.modules(locksmith=True, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)
    server.start()
    server.cmd("ls region list", r"Region enforcement: false")
    server.cmd("ls region list", r"Spawn radius: 64")
    record(phase, "region settings survive restarts", True)
    server.testkit(phase, "remove")
    server.cmd("sphinx-kit status", r"shops: \d+")
    server.clean_shutdown(phase, "locksmith re-enabled")


def phase_sentinel():
    phase = "sentinel"
    server = Server("sentinel", modules=dict(locksmith=False, sentinel=True, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False))
    write_sentinel_fixture(server)
    server.set_table("sentinel", sentinel_settings())
    # The environment token overrides the file's token while running and must never be written or logged.
    server.start(env={"SENTINEL_TOKEN": "sphinx-kit-env-only-token"})
    server.cmd("sphinx-kit status", r"discord: (not connected|connecting|attempting|logging|waiting|initializing|failed|login)")
    record(phase, "Discord outage is reported without secrets", "sphinx-kit-smoke-test-token" not in server.log)
    expect(phase, "expired ban lifted at startup", server.seen(r"Ban of Old expired", 30))
    time.sleep(1)
    server.cmd("sban Pat 2 testing outages", r"Banned Pat for 2 days: testing outages")
    record(phase, "/sban works while Discord is down", True)
    server.wait_for(r"Discord is not connected|Posting the ban to Discord failed|has no linked Discord account", 60)
    record(phase, "/sban warns that Discord is unreachable", True)
    server.cmd("banlist players", r"Pat was banned")
    server.cmd("sban Pat 99 too long", r"A ban can last at most 30 days")
    server.cmd("pardon Pat", r"Unbanned Pat")
    server.wait_for(r"Ban of Pat was pardoned", 30)
    record(phase, "pardon lifts the Sentinel ban", True)

    server.set_table("sentinel", sentinel_settings(guild="not-a-guild"))
    guild_error = r"Sentinel · sentinel\.discord\.guild_id must be empty or a Discord ID of 17 to 20 digits\. Kept the previous settings\."
    server.cmd("sentinel reload", guild_error)
    server.cmd("sphinx-kit reload", r"sentinel: " + guild_error)
    server.cmd("sphinx-kit status", r"features: discord=true, whitelist=true, bans=true")
    record(phase, "invalid Sentinel settings on reload keep the last valid settings", True)
    expect(phase, "the invalid value is not echoed", "not-a-guild" not in server.log)
    server.set_table("sentinel", sentinel_settings(bans=False))
    server.cmd("sentinel reload", r"Sentinel reloaded")
    server.cmd("sban Steve 1 off", r"Unknown or incomplete command")
    record(phase, "bans feature switch removes /sban", True)
    server.set_table("sentinel", sentinel_settings())
    server.cmd("sentinel reload", r"Sentinel reloaded")
    server.cmd("sban Steve 1 linked", r"Banned Steve for 1 days")

    # Sentinel's own Discord ID save path, driven from a thread like Discord's.
    before = server.settings()
    server.testkit(phase, "sentinel-ids")
    after = server.settings()
    expect(phase, "Discord ID edits change only their keys", after["sentinel"]["whitelist"].pop("channel_id") == "923456789012345678"
           and after["sentinel"]["bans"].pop("banned_role_id") == ""
           and before["sentinel"]["whitelist"].pop("channel_id") and before["sentinel"]["bans"].pop("banned_role_id")
           and after == before, str(after))
    server.cmd("sentinel reload", r"Sentinel reloaded")
    server.cmd("sphinx-kit status", r"features: discord=true")
    expect(phase, "the environment token is never written or logged",
           "sphinx-kit-env-only-token" not in server.settings_file.read_text() and "sphinx-kit-env-only-token" not in server.log)
    server.clean_shutdown(phase, "sentinel alone")

    bans = {row[1]: row for row in db_rows(server, "bans")}
    links = db_rows(server, "links")
    expect(phase, "active fixture ban kept", "Alex" in bans, str(bans))
    expect(phase, "expired ban removed from the database", "Old" not in bans, str(bans))
    expect(phase, "pardoned ban removed from the database", "Pat" not in bans, str(bans))
    expect(phase, "new ban stores the linked Discord account", bans.get("Steve", [None] * 3)[2] == "111111111111111111", str(bans))
    expect(phase, "linked accounts kept", [row[2] for row in links] == ["Steve"], str(links))
    banned = {entry["name"] for entry in json.loads(server.path("banned-players.json").read_text())}
    expect(phase, "Minecraft ban list matches", banned == {"Alex", "Steve"}, str(banned))

    server.start()
    server.cmd("banlist players", r"Alex was banned")
    server.clean_shutdown(phase, "sentinel restart")
    expect(phase, "bans and links survive restart",
           {row[1] for row in db_rows(server, "bans")} == {"Alex", "Steve"} and len(db_rows(server, "links")) == 1)


def phase_upgrade():
    phase = "upgrade"
    server = Server("upgrade", modules=None)
    world = server.path("world")
    write_legacy_locksmith(world)
    write_sentinel_fixture(server)
    legacy_sentinel = SPLIT_SENTINEL.read_text()
    legacy_sentinel = re.sub(r"(?s)\n\[features\].*", "\n", legacy_sentinel)
    legacy_sentinel = legacy_sentinel.replace('guild_id = ""', 'guild_id = "123456789012345678"').replace("sban_level = 3", "sban_level = 2")
    server.path("config/sentinel.toml").write_text(legacy_sentinel)
    server.path("config/are-you-dense.toml").write_text('[ores]\n"minecraft:diamond_ore" = 0.25\n"minecraft:deepslate_diamond_ore" = 0.25\n')
    originals = {p: sha(server.path(p)) for p in ("config/sentinel.toml", "config/are-you-dense.toml")}
    shutil.rmtree(server.path("config/sphinx-kit"))
    server.start()
    settings = server.settings()
    expect(phase, "sphinx-kit.toml created with every module on",
           {m: settings[m]["enabled"] for m in settings} == {"locksmith": True, "sentinel": True, "density": True, "item-manager": True, "towns": True, "soulbook": True, "lockout": True, "totem": True})
    expect(phase, "Sentinel settings imported", settings["sentinel"]["permissions"]["sban_level"] == 2
           and settings["sentinel"]["discord"]["guild_id"] == "123456789012345678", str(settings["sentinel"]))
    expect(phase, "Are You Dense settings imported", settings["density"]["ores"]
           == {"minecraft:diamond_ore": 0.25, "minecraft:deepslate_diamond_ore": 0.25})
    expect(phase, "no split settings files or backups are created", server.split_files() == []
           and not list(server.path("config/sphinx-kit").glob("*.bak")), str(server.split_files()))
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.25")
    server.cmd("ls region list", r"Region enforcement: false")
    server.cmd("ls region list", r"Spawn radius: 42")
    server.cmd("ls region list", r"market minecraft:overworld -50 -64 -50 to 50 320 50")
    server.cmd("sphinx-kit status", r"shops: 2")
    expect(phase, "unreadable legacy shop record reported, not dropped", "Keeping an unreadable shop record unchanged" in server.log)
    expect(phase, "expired legacy ban lifted at startup",
           "Ban of Old expired" in server.log or server.wait_for(r"Ban of Old expired", 30) is not None)
    server.testkit(phase, "legacyitem")
    server.testkit(phase, "unreadable")
    server.clean_shutdown(phase, "first start after upgrade")

    shops = read_nbt(world / "data/locksmith/shops.dat")["data"]["Shops"]
    expect(phase, "shop records preserved, including the unreadable one",
           sorted(s["PriceItem"] for s in shops) == ["minecraft:diamond", "minecraft:emerald", "minecraft:gold_ingot", "removedmod:coin"],
           str(shops))
    expect(phase, "shop ownership preserved", all(s["Owner"] == uuid_ints(offline_uuid("Owner")) for s in shops))

    edited = server.settings_file.read_text().replace("max_days = 365", "max_days = 90") \
        .replace('"minecraft:diamond_ore" = 0.25', '"minecraft:diamond_ore" = 3.0') \
        .replace('"minecraft:deepslate_diamond_ore" = 0.25', '"minecraft:deepslate_diamond_ore" = 3.0')
    server.settings_file.write_text(edited)
    server.start()
    server.cmd("ayd list", r"deepslate_diamond_ore = 3\.0")
    server.cmd("sban Alex 91 again", r"A ban can last at most 90 days")
    server.cmd("sphinx-kit status", r"shops: 3")  # two legacy shops plus the one the legacyitem scenario placed
    server.clean_shutdown(phase, "second start after editing new settings")
    expect(phase, "edits to new settings kept on the second start", "max_days = 90" in server.settings_file.read_text()
           and server.settings()["density"]["ores"]["minecraft:diamond_ore"] == 3.0)
    expect(phase, "standalone config files left unchanged", all(sha(server.path(p)) == h for p, h in originals.items()))
    shops_again = read_nbt(world / "data/locksmith/shops.dat")["data"]["Shops"]
    expect(phase, "no shop records lost or duplicated", len(shops_again) == 4, str(shops_again))
    expect(phase, "links and bans not duplicated", len(db_rows(server, "links")) == 1 and {r[1] for r in db_rows(server, "bans")} == {"Alex"})

    # Unreadable shop data must stop the server instead of being replaced with an empty list.
    shops_file = world / "data/locksmith/shops.dat"
    shops_file.write_bytes(b"not nbt at all")
    before = sha(shops_file)
    server.start(expect_boot=False)
    code = server.wait_exit()
    expect(phase, "unreadable shop file stops the server", re.search(r"Could not read .*shops\.dat", server.log) is not None, f"exit {code}")
    expect(phase, "unreadable shop file left untouched", sha(shops_file) == before)

    # Readable NBT in the wrong layout must stop the server too, not load as an empty shop list.
    for name, data in (("shops", {"data": {"Shops": 5}}), ("shops", {"data": {}}), ("regions", {"data": {"Regions": "x"}})):
        server.path(f"world/data/locksmith/{name}.dat").unlink(missing_ok=True)
        write_legacy_locksmith(world)
        target = world / f"data/locksmith/{name}.dat"
        write_nbt(target, {**data, "DataVersion": legacy_data_version()})
        before = sha(target)
        server.start(expect_boot=False)
        code = server.wait_exit()
        label = f"{name}.dat with {data['data']}"
        expect(phase, f"{label} stops the server", re.search(rf"Could not read .*{name}\.dat", server.log) is not None, f"exit {code}")
        expect(phase, f"{label} left untouched", sha(target) == before)
    write_legacy_locksmith(world)
    phase_upgrade_split()


def phase_upgrade_split():
    """Sphinx Kit before the combined file: a three-module switches file and one settings file per module."""
    phase = "upgrade"
    server = Server("upgrade-split", modules=dict(locksmith=True, sentinel=True, density=True), extra_mods=())
    server.modules(locksmith=True, sentinel=True, density=True, legacy=True)
    switches = server.settings_file.read_text().replace("[modules]", "# Sphinx Kit modules\n[modules]")
    server.settings_file.write_text(switches)
    write_sentinel_fixture(server)
    sk = server.path("config/sphinx-kit")
    (sk / "locksmith.toml").write_text("# Locksmith shop settings.\n[shops]\n# radius\ndefault_spawn_radius = 48\n")
    (sk / "sentinel.toml").write_text(sentinel_config(extra="").replace("max_days = 30", "max_days = 21"))
    (sk / "density.toml").write_text('[ores]\n"minecraft:diamond_ore" = 0.5\n"minecraft:deepslate_diamond_ore" = 0.5\n')
    (sk / "item-manager.toml").write_text('# rules\n[limits]\ncount_bundle_contents = true\ncount_shulker_contents = false\n\n[items."minecraft:elytra"]\nlimit = 1\n')
    # A stale standalone file loses to config/sphinx-kit/density.toml.
    server.path("config/are-you-dense.toml").write_text('[ores]\n"minecraft:diamond_ore" = 9.0\n')
    sources = ["config/sphinx-kit/sphinx-kit.toml", "config/sphinx-kit/locksmith.toml", "config/sphinx-kit/sentinel.toml",
               "config/sphinx-kit/density.toml", "config/sphinx-kit/item-manager.toml", "config/are-you-dense.toml"]
    originals = {p: sha(server.path(p)) for p in sources}
    server.start()
    backup = sk / "sphinx-kit.toml.switches.bak"
    expect(phase, "split upgrade backs up the exact switches file", backup.exists() and sha(backup) == originals["config/sphinx-kit/sphinx-kit.toml"])
    settings = server.settings()
    expect(phase, "split upgrade imports every module file",
           settings["locksmith"] == {"enabled": True, "default_spawn_radius": 48}
           and settings["sentinel"]["bans"]["max_days"] == 21 and settings["sentinel"]["bans"]["enabled"] is True
           and settings["density"]["ores"] == {"minecraft:diamond_ore": 0.5, "minecraft:deepslate_diamond_ore": 0.5}
           and settings["item-manager"] == {"enabled": True, "count_bundle_contents": True, "count_shulker_contents": False,
                                            "protect": IM_UNPROTECTED, "items": {"minecraft:elytra": {"limit": 1}}}, str(settings))
    expect(phase, "split upgrade leaves the module files untouched",
           all(sha(server.path(p)) == h for p, h in originals.items() if p != "config/sphinx-kit/sphinx-kit.toml"))
    server.cmd("ayd set minecraft:diamond_ore 2", r"Configuration saved")
    server.cmd("im limit elytra 3", r"minecraft:elytra: limit 3")
    server.cmd("sban Alex 22 too long", r"A ban can last at most 21 days")
    server.cmd("sphinx-kit reload", r"item-manager: ok")
    server.clean_shutdown(phase, "split upgrade first start")
    for restart in (1, 2):
        server.start()
        server.cmd("ayd list", r"deepslate_diamond_ore = 2\.0")
        server.cmd("sphinx-kit status", r"item rules: 1 \(rates 0, chances 0, limits 1")
        server.cmd("banlist players", r"Alex was banned")
        server.clean_shutdown(phase, f"split upgrade restart {restart}")
    settings = server.settings()
    expect(phase, "edits survive restarts over stale module files", settings["density"]["ores"]["minecraft:diamond_ore"] == 2.0
           and settings["item-manager"]["items"]["minecraft:elytra"]["limit"] == 3, str(settings))
    expect(phase, "stale module files stay unchanged and no new ones appear",
           all(sha(server.path(p)) == h for p, h in originals.items() if p != "config/sphinx-kit/sphinx-kit.toml")
           and server.split_files() == ["density.toml", "item-manager.toml", "locksmith.toml", "sentinel.toml"], str(server.split_files()))
    expect(phase, "the backup is written once", sorted(p.name for p in sk.glob("*.bak")) == ["sphinx-kit.toml.switches.bak"])
    expect(phase, "split upgrade keeps bans and links", {r[1] for r in db_rows(server, "bans")} == {"Alex"} and len(db_rows(server, "links")) == 1)


def luckperms_libraries(server):
    """LuckPerms downloads its own libraries on first start. Only its library hosts are reachable,
    and the files are cached so later runs stay offline. Returns the JVM flags for that."""
    libs = CACHE / "luckperms-libs"
    libs.mkdir(parents=True, exist_ok=True)
    server.path("mods/luckperms").mkdir(parents=True, exist_ok=True)
    if not server.path("mods/luckperms/libs").exists():
        server.path("mods/luckperms/libs").symlink_to(libs)
    return ["-Dhttp.nonProxyHosts=libraries.luckperms.net|repo1.maven.org", "-DsocksProxyHost="]


def phase_luckperms():
    phase = "luckperms"
    server = Server("luckperms", modules=dict(locksmith=True, sentinel=True, density=True, item_manager=True, towns=True), extra_mods=[CACHE / "LuckPerms-Fabric.jar"])
    write_usercache(server, ["Owner", "Buyer"])
    server.set_table("sentinel", sentinel_settings())
    server.start(jvm=luckperms_libraries(server))
    owner = offline_uuid("Owner")

    def perms():
        output = server.testkit(phase, "perms")
        return dict(re.search(r"PERM Owner (\S+)=(\w+)", line).groups() for line in output if "SKTEST PERM" in line)

    defaults = perms()
    expect(phase, "defaults without grants match vanilla levels", defaults == {
        "sphinx-kit.admin": "false", "sphinx-kit.locksmith.admin": "false", "sphinx-kit.locksmith.sell": "true",
        "sphinx-kit.sentinel.ban": "false", "sphinx-kit.density.edit": "false", "sphinx-kit.itemmanager.edit": "false",
        "sphinx-kit.towns.admin": "false", "sphinx-kit.lockout.admin": "false", "sphinx-kit.soulbook.admin": "false",
        "sphinx-kit.totem.edit": "false"}, str(defaults))
    server.cmd(f"lp user {owner} permission set sentinel.command.sban true", r"Set sentinel\.command\.sban to true")
    time.sleep(1)
    expect(phase, "old Sentinel grant allows /sban", perms()["sphinx-kit.sentinel.ban"] == "true")
    server.cmd(f"lp user {owner} permission set sphinx-kit.sentinel.ban false", r"Set sphinx-kit\.sentinel\.ban to false")
    time.sleep(1)
    expect(phase, "new node overrides the old grant", perms()["sphinx-kit.sentinel.ban"] == "false")
    server.cmd(f"lp user {owner} permission unset sphinx-kit.sentinel.ban", r"Unset sphinx-kit\.sentinel\.ban")
    server.cmd(f"lp user {owner} permission set sentinel.command.sban false", r"Set sentinel\.command\.sban to false")
    time.sleep(1)
    expect(phase, "old Sentinel denial still denies", perms()["sphinx-kit.sentinel.ban"] == "false")
    for node in ("sphinx-kit.locksmith.admin", "sphinx-kit.density.edit", "sphinx-kit.itemmanager.edit", "sphinx-kit.admin"):
        server.cmd(f"lp user {owner} permission set {node} true", rf"Set {re.escape(node)} to true")
    time.sleep(1)
    granted = perms()
    expect(phase, "new nodes grant access", all(granted[n] == "true" for n in ("sphinx-kit.locksmith.admin", "sphinx-kit.density.edit", "sphinx-kit.itemmanager.edit", "sphinx-kit.admin")), str(granted))
    server.cmd(f"lp user {owner} permission set sphinx-kit.itemmanager.edit false", r"Set sphinx-kit\.itemmanager\.edit to false")
    time.sleep(1)
    expect(phase, "an explicit denial removes /im access", perms()["sphinx-kit.itemmanager.edit"] == "false")
    server.cmd(f"lp user {owner} permission set sphinx-kit.locksmith.sell false", r"Set sphinx-kit\.locksmith\.sell to false")
    time.sleep(1)
    expect(phase, "new node denies a default grant", perms()["sphinx-kit.locksmith.sell"] == "false")
    server.clean_shutdown(phase, "with LuckPerms")


def im_settings(server):
    return server.settings()["item-manager"]


def im_switches(server, bundles, shulkers):
    """Rewrites the storage switches in sphinx-kit.toml and reloads, keeping every rule."""
    text = server.settings_file.read_text()
    text = re.sub(r"count_bundle_contents = \w+", f"count_bundle_contents = {str(bundles).lower()}", text)
    text = re.sub(r"count_shulker_contents = \w+", f"count_shulker_contents = {str(shulkers).lower()}", text)
    server.settings_file.write_text(text)
    server.cmd("sphinx-kit reload", r"item-manager: ok")


def perf_lines(output):
    return {m.group(1): int(m.group(2)) for line in output for m in [re.search(r"PERF (\w+) ns_per_op=(\d+)", line)] if m}


def load_p95(server, phase, label, during=None):
    """Runs the test kit's 200-tick load and returns (work p95, tick p95) in microseconds."""
    server.testkit(phase, "im-load")
    if during:
        during()
    match = server.wait_for(r"PERF load work_p50_us=(\d+) work_p95_us=(\d+) tick_p95_us=(\d+)", 120)
    server.wait_for(r"SKTEST LOADDONE", 30)
    work, tick = int(match.group(2)), int(match.group(3))
    print(f"PERF [{phase}] {label}: work p95 {work} us, tick p95 {tick} us", flush=True)
    return work, tick


PERF = {}


def phase_item_manager():
    phase = "item-manager"

    # IM-1. An upgraded sphinx-kit.toml has no item-manager switch, so the module starts with its default.
    server = Server("item-manager")
    server.modules(locksmith=True, sentinel=False, density=False, legacy=True)
    write_usercache(server, ["Owner", "Buyer", "Pat"])
    server.start()
    expect(phase, "an older three-module sphinx-kit.toml enables Item Manager", re.search(r"Module item-manager is enabled", server.log))
    # Nobody has died yet, so this fails if the death ID is only registered on the first death.
    server.cmd("forceload add 0 0", r"force loaded|[Mm]arked chunk")
    server.cmd('summon item 0 300 0 {NoGravity:1b,Tags:["saved_drop"],Item:{id:"minecraft:shield"},"fabric:attachments":{"sphinx-kit:death":[I;1,2,3,4]}}',
               r"Summoned new")
    server.cmd('data get entity @e[tag=saved_drop,limit=1] "fabric:attachments"', r"sphinx-kit:death.*\[I; 1, 2, 3, 4\]")
    server.cmd("kill @e[tag=saved_drop]", r"Killed")
    server.cmd("forceload remove 0 0", r"[Uu]nmarked chunk")
    record(phase, "saved death drops keep their death ID after a restart", True)
    settings = im_settings(server)
    expect(phase, "the Item Manager table has every switch and no rules",
           settings == {"enabled": True, "count_bundle_contents": True, "count_shulker_contents": True, "protect": IM_UNPROTECTED}, str(settings))
    server.cmd("im rates diamond 2", r"minecraft:diamond: rate 2\.0")
    server.cmd("im limit minecraft:diamond 16", r"minecraft:diamond: limit 16")
    server.cmd("im enchant diamond_sword false", r"minecraft:diamond_sword: enchanting blocked")
    server.cmd("im limit diamond reset", r"minecraft:diamond: no limit")
    server.cmd("im limit diamond reset", r"minecraft:diamond: no limit")
    record(phase, "edits confirm the canonical ID and repeated reset is safe", True)
    for command, error in (("im rates diamond -1", r"rate -1 cannot be negative"),
                           ("im rates diamond NaN", r"rate NaN must be a finite number"),
                           ("im rates diamond 101", r"rate 101 exceeds the maximum of 100"),
                           ("im chance diamond 101", r"chance 101 exceeds the maximum of 100"),
                           ("im limit diamond 1.5", r'limit "1\.5" must be a whole number'),
                           ("im limit diamond 2147483648", r"limit 2147483648 exceeds the maximum"),
                           ("im limit diamond -3", r"limit -3 cannot be negative"),
                           ("im enchant diamond yes", r"Unknown or incomplete command"),
                           ("im rates notanitem 2", r"unknown item: minecraft:notanitem")):
        server.cmd(command, error)
    for command, error in (("im enchant diamond_sword sharpness 256", r"level 256 exceeds the maximum of 255"),
                           ("im enchant diamond_sword sharpness x", r'level "x" must be a whole number'),
                           ("im enchant diamond_sword sharpnes 1", r"unknown enchantment: minecraft:sharpnes"),
                           ("im enchant diamond_sword sharpnes reset", r"unknown enchantment: minecraft:sharpnes"),
                           ("im reset notanitem", r"unknown item: minecraft:notanitem")):
        server.cmd(command, error)
    record(phase, "invalid values are rejected with the offending value", True)
    server.testkit(phase, "im-perms")
    before = server.settings_file.read_text()
    server.cmd("im enchant elytra mending 0", r"minecraft:elytra: minecraft:mending blocked")
    server.cmd("im enchant elytra minecraft:unbreaking 2", r"minecraft:elytra: minecraft:unbreaking limited to level 2")
    expect(phase, "enchantment limits are saved", im_settings(server)["items"].get("minecraft:elytra") == {
        "enchantments": {"minecraft:mending": 0, "minecraft:unbreaking": 2}}, server.settings_file.read_text())
    server.cmd("im enchant elytra mending reset", r"minecraft:elytra: minecraft:mending no level limit")
    server.cmd("im enchant elytra reset", r"minecraft:elytra: no enchanting rules")
    server.cmd("im limit elytra 1", r"limit 1")
    server.cmd("im reset elytra", r"minecraft:elytra: all rules reset")
    expect(phase, "/im reset leaves other rules and the file as they were", server.settings_file.read_text() == before)
    server.cmd("im enchant elytra mending 0", r"blocked")
    server.cmd("im reset all", r"reset all item rules \(3\)")
    expect(phase, "/im reset all removes every rule", not im_settings(server).get("items"))
    server.cmd("im rates diamond 2", r"rate 2\.0")
    server.cmd("im enchant diamond_sword false", r"enchanting blocked")
    settings = im_settings(server)
    expect(phase, "the file holds only the overrides", settings.get("items") == {
        "minecraft:diamond": {"rate": 2.0}, "minecraft:diamond_sword": {"enchant": False}}, str(settings))
    server.cmd("sphinx-kit status", r"item rules: 2 \(rates 1, chances 0, limits 0, enchanting blocked 1, enchantment limits 0\)")

    saved = server.settings_file.read_text()
    server.set_table("item-manager", {"count_bundle_contents": True, "count_shulker_contents": True, "items": {"diamond": {"rate": -5}}})
    broken = server.settings_file.read_text()
    server.cmd("sphinx-kit reload", r"item-manager: Item Manager · item-manager\.items\.diamond\.rate must be a number from 0 to 100\. Kept the previous settings\.")
    server.status(*STATUS_ITEM_RULE)
    server.cmd("sphinx-kit status", r"item rules: 2 ")
    record(phase, "a malformed reload keeps the last valid settings and reports the setting", True)
    server.cmd("im rates diamond 3", r"the Item Manager settings in config/sphinx-kit/sphinx-kit\.toml changed since they were applied; run /sphinx-kit reload first, kept the previous settings")
    expect(phase, "an edit never overwrites a file changed on disk", server.settings_file.read_text() == broken)
    server.settings_file.write_text(saved)
    server.cmd("sphinx-kit reload", r"item-manager: ok")
    server.clean_shutdown(phase, "rules edited")

    server.start()
    server.cmd("sphinx-kit status", r"item rules: 2 \(rates 1, chances 0, limits 0, enchanting blocked 1, enchantment limits 0\)")
    record(phase, "rules survive a restart", True)

    # IM-1 performance: edits and reloads while a player works a chest.
    def edits():
        for i in range(20):
            server.send(f"im rates cobblestone {1 + i / 10}")
            server.send("sphinx-kit reload")
    PERF["edits during load"] = load_p95(server, phase, "edits and reloads during load", during=edits)
    server.cmd("im rates cobblestone 1", r"minecraft:cobblestone: rate 1\.0")

    # IM-2. Loot from every source at four rates.
    for rate in ("0", "0.5", "1", "2"):
        server.cmd(f"im rates diamond {rate}", r"minecraft:diamond: rate")
        server.cmd(f"im rates chicken {rate}", r"minecraft:chicken: rate")
        server.cmd("im rates shulker_box 2", r"minecraft:shulker_box: rate 2\.0")
        server.testkit(phase, "im-loot", timeout=300)
    server.cmd("im rates diamond 1", r"minecraft:diamond: rate 1\.0")
    server.cmd("im rates chicken 1", r"minecraft:chicken: rate 1\.0")
    server.cmd("im rates shulker_box 1", r"minecraft:shulker_box: rate 1\.0")

    server.cmd("im protect armor", r"armor: death drops reserved for their owner")
    server.cmd("im protect tools true", r"tools: death drops reserved for their owner")
    server.cmd("sphinx-kit status", r"death drops reserved for their owner: armor, tools")
    server.testkit(phase, "im-protect")
    server.cmd("im protect armor false", r"armor: death drops free for anyone")
    server.cmd("im protect tools false", r"tools: death drops free for anyone")

    # The remaining loot sources at three rates, then chances.
    for rate in ("0", "1", "2"):
        server.cmd(f"im rates diamond {rate}", r"minecraft:diamond: rate")
        server.testkit(phase, "im-sources", timeout=300)
    server.cmd("im rates diamond 1", r"minecraft:diamond: rate 1\.0")
    server.cmd("im chance heavy_core", r"reward_ominous — 7\.5%")
    for chance in ("0", "50", "100", "reset"):
        server.cmd(f"im chance diamond {chance}", r"minecraft:diamond: chance")
        server.cmd(f"im chance heavy_core {chance}", r"minecraft:heavy_core: chance")
        server.cmd(f"im chance crossbow {chance}", r"minecraft:crossbow: chance")
        server.testkit(phase, "im-chances", timeout=300)

    # IM-3. Caps on diamonds, planks, logs and water buckets, at plank and diamond rates 0 and 2.
    for item, cap in (("diamond", 16), ("oak_planks", 16), ("oak_log", 16), ("water_bucket", 0)):
        server.cmd(f"im limit {item} {cap}", rf"minecraft:{item}: limit {cap}")
    for rate in ("0", "2"):
        server.cmd(f"im rates oak_planks {rate}", r"minecraft:oak_planks: rate")
        server.cmd(f"im rates diamond {rate}", r"minecraft:diamond: rate")
        server.testkit(phase, "im-limits")
    server.cmd("im rates oak_planks 1", r"rate 1\.0")
    server.cmd("im rates diamond 1", r"rate 1\.0")
    server.testkit(phase, "im-shop")
    server.cmd("im limit oak_log 0", r"minecraft:oak_log: limit 0")
    server.testkit(phase, "im-shop")
    for bundles, shulkers in ((True, True), (False, True), (True, False), (False, False)):
        im_switches(server, bundles, shulkers)
        server.testkit(phase, "im-storage")
    im_switches(server, True, True)
    server.cmd("im limit diamond reset", r"minecraft:diamond: no limit")
    server.testkit(phase, "im-collect")
    guarded = (("gold_ingot", 66), ("glass_bottle", 0), ("emerald", 0), ("bucket", 0), ("enchanted_book", 0), ("writable_book", 0), ("book", 0))
    for item, cap in guarded:
        server.cmd(f"im limit {item} {cap}", rf"minecraft:{item}: limit {cap}")
    server.testkit(phase, "im-guard")
    for item, _ in guarded:
        server.cmd(f"im limit {item} reset", rf"minecraft:{item}: no limit")

    # IM-4. Enchanting at both stations, then Locksmith's anvil shop creation.
    server.cmd("im enchant diamond_sword false", r"enchanting blocked")
    server.testkit(phase, "im-enchant")
    server.testkit(phase, "create")
    record(phase, "Locksmith anvil shop creation still works", True)

    # Performance probes with rules in place.
    server.cmd("im limit diamond 16", r"limit 16")
    PERF["rules"] = perf_lines(server.testkit(phase, "im-perf", timeout=600))
    PERF["load with rules"] = load_p95(server, phase, "load with rules")
    server.clean_shutdown(phase, "all units")

    # The same probes with no rules, and with the module switched off as the vanilla baseline.
    server.set_table("item-manager", {"count_bundle_contents": True, "count_shulker_contents": True})
    server.start()
    PERF["no rules"] = perf_lines(server.testkit(phase, "im-perf", timeout=600))
    PERF["load no rules"] = load_p95(server, phase, "load no rules")
    server.clean_shutdown(phase, "no rules")
    server.modules(locksmith=True, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)
    server.start()
    server.cmd("sphinx-kit modules", r"item-manager: disabled")
    server.cmd("im rates diamond 2", r"Unknown or incomplete command|Incorrect argument")
    record(phase, "a disabled Item Manager registers no /im", True)
    PERF["off"] = perf_lines(server.testkit(phase, "im-perf", timeout=600))
    PERF["load off"] = load_p95(server, phase, "load module off")
    server.clean_shutdown(phase, "module off")
    expect(phase, "the settings are kept while switched off", im_settings(server) ==
           {"enabled": False, "count_bundle_contents": True, "count_shulker_contents": True}, str(im_settings(server)))

    # An invalid file at startup fails only this module and is left as it was.
    server.modules(locksmith=True, sentinel=False, density=False, item_manager=True)
    server.set_table("item-manager", {"items": {"diamond": {"limit": 1.5}}})
    invalid = server.settings_file.read_text()
    server.start()
    server.cmd("sphinx-kit modules", r"item-manager: failed")
    server.cmd("sphinx-kit modules", r"locksmith: enabled")
    server.cmd("im rates diamond 2", r"Unknown or incomplete command|Incorrect argument")
    server.clean_shutdown(phase, "invalid file at startup")
    expect(phase, "an invalid file at startup is preserved", server.settings_file.read_text() == invalid)
    (WORK / "item-manager-perf.json").write_text(json.dumps(PERF, indent=2))


def phase_soulbook():
    phase = "soulbook"
    server = Server("soulbook", modules=dict(locksmith=False, sentinel=False, density=False, item_manager=False, towns=False, soulbook=True)).start()
    server.cmd("whitelist off", r"Whitelist is now turned off")
    server.cmd("sphinx-kit status", r"active soul curses: 0")
    soul, thrower = Client(server, "Soul"), Client(server, "Thrower")
    server.testkit(phase, "sb-arena")

    def slot(player):
        return server.cmd(f"data get entity {player} Inventory[{{Slot:0b}}]", rf"{player} has the following entity data: (.*)").group(1)

    def sign(quill, title):
        server.cmd(f"item replace entity Soul hotbar.0 with {quill}", r"Replaced .* on Soul")
        soul.sign_book(title)
        deadline = time.monotonic() + 30
        while "minecraft:written_book" not in (item := slot("Soul")):
            if time.monotonic() > deadline:
                raise TimeoutError(f"the book was never signed: {item}")
            time.sleep(0.1)
        return item

    def death(message):
        return server.seen(rf": {message}$", 10)

    def revive():
        soul.respawn()
        server.testkit(phase, "sb-home")

    owner = "soulbook_owner"
    diary = sign("writable_book", "Diary")
    expect(phase, "signing an ordinary book binds nothing", owner not in diary, diary)
    named = sign('writable_book[custom_name="SOULBOOK"]', "Diary")
    expect(phase, "signing a quill named soulbook binds it", owner in named, named)
    server.cmd("item replace entity Soul hotbar.0 with writable_book", r"Replaced .* on Soul")
    soul.sign_book("SoulBook")
    time.sleep(1)
    refused = slot("Soul")
    expect(phase, "a second soulbook is refused and its draft kept", "minecraft:writable_book" in refused and "Some words" in refused, refused)
    server.cmd("soulbook reset Soul", r"Soul's soulbook no longer works")
    server.cmd("soulbook reset Soul", r"Soul has no soulbook")
    titled = sign("writable_book", "SoulBook")
    expect(phase, "signing with the title soulbook binds the book", owner in titled, titled)
    server.cmd("item replace entity Thrower hotbar.0 from entity Soul hotbar.0", r"Replaced .* on Thrower")

    server.testkit(phase, "sb-limit")

    # Peaceful heals 1 health a second, exactly what the burning takes.
    server.cmd("difficulty peaceful", r"difficulty")
    server.cmd("effect give Soul water_breathing infinite", r"Applied .*effect")
    server.testkit(phase, "sb-fire")
    server.cmd("sphinx-kit status", r"active soul curses: 1")
    soul.leave(server)
    soul = Client(server, "Soul")
    server.testkit(phase, "sb-burning")
    expect(phase, "burning kills with its message after a relog, with water breathing, on peaceful", death("Soul's soul was burnt by Thrower"))
    revive()
    server.testkit(phase, "sb-protected-burning")
    revive()
    server.testkit(phase, "sb-protected-drowning")
    revive()

    server.cmd("difficulty normal", r"difficulty")
    server.testkit(phase, "sb-water")
    server.clean_shutdown(phase, "while drowning")
    server.start()
    server.cmd("sphinx-kit status", r"active soul curses: 1")
    soul, thrower = Client(server, "Soul"), Client(server, "Thrower")
    server.testkit(phase, "sb-home")
    server.testkit(phase, "sb-drowning")
    bubbles = list(dict.fromkeys(soul.air))
    expect(phase, "the bubbles run out one tick at a time and never come back",
           soul.air == sorted(soul.air, reverse=True) and bubbles == list(range(bubbles[0], -1, -1)), str(soul.air))
    expect(phase, "drowning kills on dry land with its message after a server restart", death("Soul's soul was drowned by Thrower"))
    server.cmd("sphinx-kit status", r"active soul curses: 0")
    revive()

    # A renamed book has no recorded owner, so its author's name decides.
    server.cmd("item replace entity Thrower hotbar.0 with written_book[custom_name=\"Soulbook\","
               "written_book_content={title:\"Diary\",author:\"Soul\"}]", r"Replaced .* on Thrower")
    server.testkit(phase, "sb-fire")
    server.testkit(phase, "sb-burning")
    server.cmd("item replace entity Thrower hotbar.0 with air", r"Replaced .* on Thrower")
    revive()
    sign("writable_book", "SoulBook")
    server.cmd("item replace entity Thrower hotbar.0 from entity Soul hotbar.0", r"Replaced .* on Thrower")

    # Keeps mobs from killing the players while they wait.
    server.cmd("difficulty peaceful", r"difficulty")
    server.testkit(phase, "sb-tall-wall")
    server.testkit(phase, "sb-chase", timeout=300)
    server.testkit(phase, "sb-terrain", timeout=600)

    server.testkit(phase, "sb-home")
    soul.leave(server)
    server.testkit(phase, "sb-water-offline")
    thrower.item_updates.clear()
    server.testkit(phase, "sb-fire-offline")
    updates = list(thrower.item_updates)
    changes = [when for i, (when, hidden) in enumerate(updates) if i == 0 or hidden != updates[i - 1][1]]
    gaps = [b - a for a, b in zip(changes, changes[1:])]
    expect(phase, "an offline owner's book blinks for players nearby twice a second",
           len(gaps) >= 8 and 0.4 < sorted(gaps)[len(gaps) // 2] < 0.6, f"{updates}")
    server.testkit(phase, "sb-lava-offline")
    server.cmd("sphinx-kit status", r"active soul curses: 0")
    record(phase, "an offline signer is never cursed", True)
    server.clean_shutdown(phase, "module on")

    server.modules(locksmith=False, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False)
    server.start()
    server.cmd("sphinx-kit modules", r"soulbook: disabled")
    soul, thrower = Client(server, "Soul"), Client(server, "Thrower")
    server.testkit(phase, "sb-home")
    server.testkit(phase, "sb-disabled")
    server.clean_shutdown(phase, "module off")


def phase_lockout():
    phase = "lockout"
    server = Server(phase, modules=dict(locksmith=False, sentinel=False, density=False, item_manager=False,
                                        towns=False, soulbook=False, lockout=True), testkit=False)
    write_usercache(server, ["Traveler"])
    log = server.path("world/data/sphinx-kit/lockout_logs")

    def dimension(expected):
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline:
            current = server.cmd("data get entity Traveler Dimension", r'entity data: "minecraft:(\w+)"', 15)
            if current.group(1) == expected:
                return
            time.sleep(0.2)
        raise AssertionError(f"Traveler did not reach {expected}")

    def portal(block):
        server.cmd(f"execute at Traveler run setblock ~ ~ ~ {block}", r"Changed the block")

    def denied(block, origin, destination):
        portal(block)
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            if log.exists() and log.read_text().endswith(f" Traveler -> minecraft:{destination}\n"):
                break
            time.sleep(0.1)
        dimension(origin)
        expect(phase, f"{block} from {origin} to {destination} blocked and logged",
               log.exists() and log.read_text().endswith(f" Traveler -> minecraft:{destination}\n"))
        portal("air")
        time.sleep(0.8)  # Vanilla's ten-tick portal cooldown.

    server.start()
    try:
        server.cmd("whitelist add Traveler", "Added Traveler")
        server.cmd("lockout logs", "No blocked portal attempts")
        player = Client(server, "Traveler")
        server.cmd("gamemode creative Traveler", "Creative Mode")
        server.cmd("tp Traveler 0.5 200 0.5", "Teleported Traveler")
        server.cmd("lockout lock nether", "the_nether is now locked")
        server.cmd("lockout lock nether", "the_nether is already locked")
        denied("nether_portal", "overworld", "the_nether")
        server.cmd("lockout whitelist add Traveler", "can now bypass")
        player.leave(server)
    finally:
        server.clean_shutdown(phase, "locks saved")

    server.start()
    try:
        server.cmd("lockout", "Locked dimensions: nether. Whitelisted players: 1")
        server.cmd("lockout logs", r"T\d\d:\d\d:\d\dZ Traveler -> minecraft:the_nether")
        player = Client(server, "Traveler")
        portal("nether_portal")
        dimension("the_nether")
        record(phase, "a whitelisted player crosses a locked portal after restart", True)
        server.cmd("lockout whitelist remove Traveler", "can no longer bypass")
        server.cmd("execute at Traveler run tp Traveler 0.5 150 0.5", "Teleported Traveler")
        server.cmd("lockout lock overworld", "overworld is now locked")
        time.sleep(0.8)
        denied("nether_portal", "the_nether", "overworld")
        server.cmd("lockout unlock overworld", "overworld is now unlocked")
        portal("nether_portal")
        dimension("overworld")
        record(phase, "a player can leave a locked Nether after the Overworld is unlocked", True)
        server.cmd("tp Traveler 4.5 200 0.5", "Teleported Traveler")
        server.cmd("lockout lock end", "the_end is now locked")
        time.sleep(0.8)
        denied("end_portal", "overworld", "the_end")
        server.cmd("execute in minecraft:the_end run tp Traveler 0.5 150 0.5", "Teleported Traveler")
        server.cmd("lockout lock overworld", "overworld is now locked")
        time.sleep(0.8)
        denied("end_portal", "the_end", "overworld")
        server.cmd("lockout logs", "Traveler -> minecraft:overworld")
        server.wait_for("Traveler -> minecraft:the_end")
        server.wait_for("Traveler -> minecraft:overworld")
        server.wait_for("Traveler -> minecraft:the_nether")
        expect(phase, "only denied attempts are logged, once each, and shown newest first", len(log.read_text().splitlines()) == 4)
        player.leave(server)
    finally:
        server.clean_shutdown(phase, "lockout after restart")


def phase_totem():
    phase = "totem"
    server = Server(phase, modules=dict(locksmith=False, sentinel=False, density=False, item_manager=False,
                                        towns=False, soulbook=False, lockout=False, totem=True), testkit=False)
    settings = server.settings()
    del settings["totem"]  # as in a settings file from before the module
    server.write_settings(settings)
    write_usercache(server, ["Holder"])

    def totems():
        return int(server.cmd("clear Holder totem_of_undying 0", r"Found (\d+) matching|No items were found").group(1) or 0)

    def hurt(survives, label):
        """Deals a lethal hit to Holder, who holds a totem in each hand."""
        server.send("clear Holder")
        for hand in ("mainhand", "offhand"):
            server.cmd(f"item replace entity Holder weapon.{hand} with totem_of_undying", r"Replaced 1 slot")
        time.sleep(0.8)  # Damage right after another hit is reduced.
        start = len(server.lines)
        server.cmd("damage Holder 1000", "Applied 1000")
        time.sleep(0.5)
        died = any("Holder died" in line for line in server.lines[start:])
        left = totems()
        expect(phase, label, died != survives and left == (1 if survives else 2), f"died {died}, totems left {left}")
        if died:
            player.respawn()
            time.sleep(0.5)

    def shown(low, high, label):
        """Checks the last cooldown the server told the client to draw, in ticks."""
        time.sleep(0.3)
        last = player.totem_cooldowns[-1] if player.totem_cooldowns else None
        expect(phase, label, last is not None and low <= last <= high, str(player.totem_cooldowns))
        player.totem_cooldowns.clear()

    server.start()
    try:
        server.cmd("totem cooldown", "totem cooldown: 30 seconds")
        server.cmd("totem cooldown -1", "must not be less than 0")
        server.cmd("whitelist add Holder", "Added Holder")
        server.cmd("gamerule keep_inventory true", r"keep_inventory.*true")
        player = Client(server, "Holder")
        hurt(True, "the first totem saves its holder")
        shown(600, 600, "using a totem shows the cooldown")
        server.cmd("execute in minecraft:the_nether run tp Holder 0.5 150 0.5", "Teleported Holder")
        shown(1, 599, "changing dimension shows the rest of the cooldown again")
        server.cmd("execute in minecraft:overworld run tp Holder 0.5 200 0.5", "Teleported Holder")
        hurt(False, "a totem on cooldown neither saves nor is used up")
        shown(1, 599, "respawning shows the rest of the cooldown again")
        hurt(False, "respawning does not reset the cooldown")
        player.leave(server)
        player = Client(server, "Holder")
        shown(1, 599, "relogging shows the rest of the cooldown again")
        hurt(False, "relogging does not reset the cooldown")
        server.cmd("totem cooldown 0", "totem cooldown: none")
        shown(0, 0, "a cooldown of 0 clears the shown cooldown")
        hurt(True, "a cooldown of 0 frees a waiting player")
        hurt(True, "a cooldown of 0 lets totems work back to back")
        server.cmd("totem cooldown 2", "totem cooldown: 2 seconds")
        time.sleep(2.5)
        hurt(True, "a totem works once the cooldown has passed")
        hurt(False, "the new cooldown applies")
        time.sleep(2)
        hurt(True, "a totem works again after waiting")
        server.cmd("totem cooldown 2147483647", "totem cooldown: 2147483647 seconds")
        hurt(False, "the longest cooldown still blocks")
        expect(phase, "the cooldown is saved", server.settings()["totem"] == {"cooldown_seconds": 2147483647}, str(server.settings()))
        server.set_table("totem", {"cooldown_seconds": 0})
        server.cmd("sphinx-kit reload", "totem: ok")
        hurt(True, "a reload applies an edited cooldown to a waiting player")
        player.leave(server)
    finally:
        server.clean_shutdown(phase, "totem")


def phase_towns():
    phase = "towns"
    server = Server("towns", modules=dict(locksmith=False, sentinel=False, density=False, item_manager=False, towns=True, soulbook=False, lockout=False, totem=False))
    towns_file = server.path("world/data/sphinx-kit/towns.dat")
    write_usercache(server, ["Buyer", "Pat", "Owner", "Miner", "Placer"])
    server.start()
    server.cmd("sphinx-kit status", r"towns: 0, forming: 0")
    server.cmd("save-all flush", r"Saved the game")
    expect(phase, "nothing is written while there are no towns", not towns_file.exists())
    for name in ("Buyer", "Pat"):
        server.cmd(f"whitelist add {name}", rf"Added {name} to the whitelist")

    def told(conn, *texts):
        """Waits for one packet that holds every text."""
        while True:
            packet = conn.read()[1].getvalue()
            if all(text.encode() in packet for text in texts):
                return

    def play(buyer, pat):
        server.wait_for(r"Pat joined the game")
        server.testkit(phase, "towns-play")
        for conn in (buyer, pat):
            told(conn, "Owner invited you to the town Alpha.", "[Accept]", "green", "/town accept Alpha")
        record(phase, "invited players get a green accept text that runs the command", True)
        for text in ("You were removed from the town Alpha.", "The town Gamma was disbanded."):
            told(pat, text)
        record(phase, "affected players are told", True)

    # /town invite takes online players only, so Buyer and Pat stay connected while the scenario runs.
    started = int(time.time() * 1000)
    vanilla_join(server.port, "Buyer", lambda buyer: vanilla_join(server.port, "Pat", lambda pat: play(buyer, pat)))
    finished = int(time.time() * 1000)
    server.cmd("sphinx-kit status", r"towns: 3, forming: 2")
    server.clean_shutdown(phase, "towns created")

    saved = read_nbt(towns_file)
    towns = {town["name"]: town for town in saved["data"]["towns"]}
    expect(phase, "only forming towns are saved with a deadline, one hour after they were created",
           "deadline" not in towns["Alpha"] and all(started <= towns[name]["deadline"] - 3600_000 <= finished for name in ("Beta", "Delta")), str(towns))
    towns["Beta"]["deadline"] = ("long", started)
    towns["Delta"]["deadline"] = ("long", towns["Delta"]["deadline"])
    write_nbt(towns_file, saved)
    server.start()
    expect(phase, "a town whose hour ended while the server was off is disbanded",
           server.seen(r"Disbanded town Beta: it did not reach 3 players within 1 hour"))
    server.cmd("sphinx-kit status", r"towns: 2, forming: 1")
    server.testkit(phase, "towns-restart")
    server.cmd("town disband Delta", r"Run /town confirm within 30 seconds to disband Delta\.")
    server.cmd("town confirm", r"Disbanded Delta\.")
    server.cmd("sphinx-kit status", r"towns: 0, forming: 0")
    record(phase, "the console disbands a town by name", True)
    server.clean_shutdown(phase, "towns after a restart")

    # One unreadable town must stop the server instead of being dropped from the file.
    towns["Delta"]["owner"] = "nobody"
    write_nbt(towns_file, saved)
    before = sha(towns_file)
    server.start(expect_boot=False)
    code = server.wait_exit()
    expect(phase, "unreadable towns stop the server", re.search(r"Could not read .*towns\.dat", server.log) is not None, f"exit {code}")
    expect(phase, "unreadable towns left untouched", sha(towns_file) == before)
    server.modules(locksmith=False, sentinel=False, density=False, item_manager=False, towns=False)
    server.start()
    server.clean_shutdown(phase, "towns disabled")
    expect(phase, "switched-off Towns leaves its file alone", sha(towns_file) == before)


def phase_status():
    """CFG-3: /sphinx-kit status checks the file as it is now, without applying it."""
    phase = "status"
    secret = "fake-secret-status-check"
    server = Server("status", modules=dict(locksmith=True, sentinel=True, density=False, item_manager=True))
    write_sentinel_fixture(server)
    server.set_table("sentinel", sentinel_settings())
    server.start()
    server.status(STATUS_CLEAN, r"spawn radius: 100")
    record(phase, "a valid file reports no problems", True)

    # An invalid radius is reported before any reload and changes nothing.
    valid = server.settings_file.read_text()
    server.set_table("locksmith", {"default_spawn_radius": -5})
    unapplied = server.settings_file.read_text()
    line = next(i + 1 for i, text in enumerate(unapplied.splitlines()) if text.startswith("default_spawn_radius"))
    radius = (rf"config/sphinx-kit/sphinx-kit\.toml · line {line}, column 24$",
              r"Locksmith · locksmith\.default_spawn_radius must be a whole number of at least 0\.$")
    server.status(*radius, r"A reload would keep the current Locksmith settings\.", r"spawn radius: 100")
    expect(phase, "status before reload names the setting and leaves the file alone", server.settings_file.read_text() == unapplied)

    # A reload with a valid item change in the same file applies the item change only.
    settings = server.settings()
    settings["item-manager"]["items"] = {"minecraft:diamond": {"rate": 2.0}}
    server.write_settings(settings)
    server.send("sphinx-kit reload")
    server.wait_for(r"locksmith: Locksmith · locksmith\.default_spawn_radius must be a whole number of at least 0\. Kept the previous settings\.")
    server.wait_for(r"item-manager: ok")
    server.status(*radius, r"Last reload failed for Locksmith\. Previous settings remain active\.",
                  r"spawn radius: 100", r"item rules: 1 \(rates 1")
    record(phase, "a reload applies the valid item change while Locksmith keeps its radius", True)

    server.set_table("locksmith", {"default_spawn_radius": 64})
    server.status(r"Last reload failed for Locksmith\.", r"The Locksmith settings are valid now\. Run /sphinx-kit reload to apply them\.",
                  r"spawn radius: 100")
    record(phase, "a fixed file keeps the failed reload visible until it applies", True)
    server.cmd("sphinx-kit reload", r"locksmith: ok")
    lines = server.status(STATUS_CLEAN, r"spawn radius: 64")
    expect(phase, "a successful reload clears the error", not any("Last reload failed" in l for l in lines), "".join(lines))
    valid = server.settings_file.read_text()

    # Broken TOML holding a fake secret: status, reload, fix, reload.
    server.settings_file.write_text(valid.replace('token = "sphinx-kit-smoke-test-token"', f'token = "{secret}\nguild_id = = 1'))
    server.status(r"config/sphinx-kit/sphinx-kit\.toml · line \d+, column \d+$", r"Invalid TOML\. A reload would apply no settings\.")
    server.send("sphinx-kit reload")
    server.wait_for(r"No settings were applied\.")
    server.status(r"Invalid TOML\. No settings were applied\.", r"spawn radius: 64")
    server.settings_file.write_text(valid)
    server.status(r"Invalid TOML\. No settings were applied\.", r"The file is valid now\. Run /sphinx-kit reload to apply it\.")
    server.cmd("sphinx-kit reload", r"sphinx-kit\.toml: ok")
    server.status(STATUS_CLEAN)
    record(phase, "broken TOML is reported, kept out, and cleared after a fixed reload", True)

    # A Sentinel validation error, reloaded through /sentinel reload.
    server.set_table("sentinel", sentinel_settings(guild=secret))
    server.status(r"Sentinel · sentinel\.discord\.guild_id must be empty or a Discord ID of 17 to 20 digits\.$",
                  r"A reload would keep the current Sentinel settings\.")
    server.cmd("sentinel reload", r"Kept the previous settings\.")
    server.status(r"Sentinel · sentinel\.discord\.guild_id", r"Last reload failed for Sentinel\. Previous settings remain active\.")
    server.set_table("sentinel", sentinel_settings())
    server.cmd("sentinel reload", r"Sentinel reloaded")
    server.status(STATUS_CLEAN)
    record(phase, "a Sentinel validation error is reported until a reload applies", True)

    # A missing file.
    moved = server.settings_file.with_name("sphinx-kit.toml.away")
    server.settings_file.rename(moved)
    server.status(r"config/sphinx-kit/sphinx-kit\.toml$", r"Could not read the file: the file does not exist\. A reload would apply no settings\.")
    server.send("sphinx-kit reload")
    server.wait_for(r"No settings were applied\.")
    server.status(r"Could not read the file: the file does not exist\. No settings were applied\.", r"spawn radius: 64")
    expect(phase, "status and reload never create the missing file", not server.settings_file.exists())
    moved.rename(server.settings_file)
    server.cmd("sphinx-kit reload", r"sphinx-kit\.toml: ok")
    server.status(STATUS_CLEAN)
    record(phase, "a missing file is reported and recovers after a reload", True)

    # Switches wait for a restart and are not errors.
    server.modules(locksmith=False, sentinel=True, density=False, item_manager=True)
    server.status(STATUS_CLEAN, r"locksmith: enabled \(disabled after restart\)")
    record(phase, "a switch change is a pending restart, not an error", True)
    server.modules(locksmith=True, sentinel=True, density=False, item_manager=True)
    expect(phase, "no secret or rejected value reaches the log", secret not in server.log)
    server.clean_shutdown(phase, "status checks")


def settings_io(server, start):
    """settings-io trace lines logged since line {start}, as (operation, file, thread)."""
    return [m.groups() for line in server.lines[start:] for m in [re.search(r"settings-io (\w+) (\S+) thread=(.*)$", line.rstrip())] if m]


def trace_settings_io(server, phase):
    """Counts settings reads and replacements per operation, on a server started with -Dsphinx-kit.trace-settings-io=true."""
    results = {}

    def traced(label, command, pattern):
        start = len(server.lines)
        server.cmd(command, pattern)
        time.sleep(1)
        results[label] = settings_io(server, start)

    traced("reload", "sphinx-kit reload", r"item-manager: ok")
    traced("ayd set", "ayd set minecraft:coal_ore 2", r"Configuration saved")
    traced("im limit", "im limit elytra 1", r"minecraft:elytra: limit 1")
    traced("sentinel ids", "sktest sentinel-ids", r"SKTEST DONE sentinel-ids failures=0")
    traced("status", "sphinx-kit status", r"database: open")
    PERF["settings io"] = {label: [list(e) for e in events] for label, events in results.items()}
    (WORK / "settings-io.json").write_text(json.dumps(PERF["settings io"], indent=2))
    reads = lambda events: [e for e in events if e[0] == "read" and e[1] == "sphinx-kit.toml"]
    replaces = lambda events: [e for e in events if e[0] == "replace"]
    expect(phase, "a steady-state reload reads sphinx-kit.toml once and writes nothing",
           len(reads(results["reload"])) == 1 and all(e[0] == "read" for e in results["reload"]), str(results["reload"]))
    for label in ("ayd set", "im limit", "sentinel ids"):
        edits = 2 if label == "sentinel ids" else 1
        expect(phase, f"{label}: one replacement per successful edit", len(replaces(results[label])) == edits, str(results[label]))
    status = results["status"]
    expect(phase, f"status with {len(RELEASE_RULES) + 1} item rules reads sphinx-kit.toml once, writes nothing, and never reads on the server thread",
           len(status) == 1 and status[0][:2] == ("read", "sphinx-kit.toml") and status[0][2] != "Server thread", str(status))


def make_stub_mod(mod_id, name):
    path = WORK / "stubs" / f"{mod_id}-stub.jar"
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as jar:
        jar.writestr("fabric.mod.json", json.dumps({"schemaVersion": 1, "id": mod_id, "version": "1.0.0", "name": name,
                                                     "environment": "*", "depends": {"minecraft": "~26.4"}}))
    return path


# A populated rules table for the status trace, on items no scenario uses.
RELEASE_RULES = {f"minecraft:{item}": {"limit": 8 + i} for i, item in enumerate(
    [f"{name}_pottery_sherd" for name in ("angler", "archer", "arms_up", "blade", "brewer", "burn", "danger", "explorer",
                                          "friend", "heart", "heartbreak", "howl", "miner", "mourner", "plenty", "prize",
                                          "sheaf", "shelter", "skull", "snort")]
    + [f"music_disc_{name}" for name in ("13", "cat", "blocks", "chirp", "far", "mall", "mellohi", "stal", "strad", "ward")])}


def phase_release():
    phase = "release"
    server = Server("release", modules=dict(locksmith=True, sentinel=True, density=True, item_manager=True, towns=True))
    write_sentinel_fixture(server)
    server.set_table("sentinel", sentinel_settings())
    server.set_table("density", {"ores": {"minecraft:diamond_ore": 0.5, "minecraft:deepslate_diamond_ore": 0.5}})
    server.set_table("item-manager", {"count_bundle_contents": True, "count_shulker_contents": True, "items": RELEASE_RULES})
    server.start(jvm=["-Dsphinx-kit.trace-settings-io=true"])
    trace_settings_io(server, phase)
    for module in ("locksmith", "sentinel", "density", "item-manager", "towns", "soulbook", "lockout", "totem"):
        server.cmd("sphinx-kit modules", rf"{module}: enabled")
    record(phase, "all modules enabled together", True)
    server.testkit(phase, "create")
    server.testkit(phase, "purchase")
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.5")
    server.cmd("sban Pat 1 together", r"Banned Pat for 1 days")
    # Minecraft 26.4 turns the whitelist on by default, so the test client has to be on it.
    server.cmd("whitelist add VanillaBot", r"Added VanillaBot to the whitelist")
    try:
        joined = vanilla_join(server.port, "VanillaBot")
        server.wait_for(r"VanillaBot joined the game", 30)
        record(phase, "vanilla client joins with every module on", joined)
    except Exception as e:
        record(phase, "vanilla client joins with every module on", False, repr(e))
        raise
    server.clean_shutdown(phase, "all modules together")

    vanilla = Server("release-vanilla", modules=dict(locksmith=False, sentinel=False, density=False, item_manager=False, towns=False, soulbook=False, lockout=False, totem=False), testkit=False)
    write_usercache(vanilla, ["VanillaBot"])
    vanilla.start()
    vanilla.cmd("whitelist add VanillaBot", r"Added VanillaBot to the whitelist")
    vanilla_join(vanilla.port, "VanillaBot")
    vanilla.wait_for(r"VanillaBot joined the game", 30)
    record(phase, "vanilla client joins with every module off", True)
    vanilla.clean_shutdown(phase, "all modules off")

    alone = Server("release-item-manager", modules=dict(locksmith=False, sentinel=False, density=False, item_manager=True, towns=False, soulbook=False, lockout=False, totem=False), testkit=False)
    write_usercache(alone, ["VanillaBot"])
    alone.start()
    alone.cmd("sphinx-kit modules", r"item-manager: enabled")
    alone.cmd("im limit diamond 16", r"minecraft:diamond: limit 16")
    alone.cmd("whitelist add VanillaBot", r"Added VanillaBot to the whitelist")
    vanilla_join(alone.port, "VanillaBot")
    alone.wait_for(r"VanillaBot joined the game", 30)
    record(phase, "vanilla client joins with Item Manager alone", True)
    alone.clean_shutdown(phase, "Item Manager alone")

    lp = Server("release-luckperms", modules=dict(locksmith=True, sentinel=True, density=True, item_manager=True, towns=True), testkit=False,
                extra_mods=[CACHE / "LuckPerms-Fabric.jar"])
    lp.set_table("sentinel", sentinel_settings())
    write_usercache(lp, ["VanillaBot"])
    lp.start(jvm=luckperms_libraries(lp))
    lp.cmd("whitelist add VanillaBot", r"Added VanillaBot to the whitelist")
    vanilla_join(lp.port, "VanillaBot")
    lp.wait_for(r"VanillaBot joined the game", 30)
    record(phase, "vanilla client joins with LuckPerms installed", True)
    lp.clean_shutdown(phase, "with LuckPerms")

    standalone = [make_stub_mod("locksmith", "Locksmith"), make_stub_mod("sentinel", "Sentinel"),
                  make_stub_mod("are-you-dense", "Are You Dense")]
    real_sentinel = ROOT.parent / "Sentinel/build/libs/sentinel-1.0.jar"
    if real_sentinel.exists():
        standalone.append(real_sentinel)
    for jar in standalone:
        conflict = Server("release-conflict", modules=None, testkit=False, extra_mods=[jar])
        conflict.start(expect_boot=False)
        code = conflict.wait_exit()
        mod_name = jar.name.split("-")[0]
        clear = re.search(r"(?i)(incompatible|breaks).*" + re.escape(mod_name.split("-")[0]), conflict.log, re.S)
        expect(phase, f"{jar.name} alongside Sphinx Kit is refused with a clear message",
               clear is not None and "Done (" not in conflict.log, f"exit {code}")


PHASES = {"core": phase_core, "density": phase_density, "locksmith": phase_locksmith, "sentinel": phase_sentinel,
          "upgrade": phase_upgrade, "luckperms": phase_luckperms, "item-manager": phase_item_manager, "towns": phase_towns, "soulbook": phase_soulbook,
          "lockout": phase_lockout, "totem": phase_totem, "status": phase_status,
          "release": phase_release}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--accept-eula", action="store_true", help="confirm that you accept the Minecraft EULA")
    parser.add_argument("--skip-build", action="store_true", help="test the jars already in build/")
    parser.add_argument("phases", nargs="*", default=list(PHASES), help="phases to run: " + " ".join(PHASES))
    args = parser.parse_args()
    unknown = [p for p in args.phases if p not in PHASES]
    if unknown:
        parser.error(f"unknown phases {unknown}, expected some of {list(PHASES)}")
    if not args.accept_eula:
        sys.exit("The test servers need the Minecraft EULA (https://aka.ms/MinecraftEULA). Rerun with --accept-eula to accept it.")
    if not args.skip_build:
        subprocess.run([str(ROOT / "gradlew"), "build", "testmodJar", "--console=plain", "-q"], cwd=ROOT, check=True)
    with zipfile.ZipFile(MOD_JAR) as jar:
        metadata = json.loads(jar.read("fabric.mod.json"))
        assert metadata["version"] == PROPS["version"] and metadata["depends"]["minecraft"] == "~" + PROPS["minecraft_version"], metadata
    WORK.mkdir(parents=True, exist_ok=True)
    shutil.rmtree(WORK / "logs", ignore_errors=True)
    prepare_cache()
    failed = []
    for name in args.phases:
        try:
            PHASES[name]()
        except Exception as e:
            failed.append(name)
            record(name, "phase completed", False, repr(e))
    passed = sum(1 for r in RESULTS if r[2])
    (WORK / "results.json").write_text(json.dumps([dict(phase=p, check=c, ok=o, detail=d) for p, c, o, d in RESULTS], indent=2))
    print(f"\n{passed}/{len(RESULTS)} checks passed. Logs: {WORK / 'logs'}. Results: {WORK / 'results.json'}")
    sys.exit(1 if failed or passed != len(RESULTS) else 0)


if __name__ == "__main__":
    main()
