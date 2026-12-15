#!/usr/bin/env python3
"""Exercise the release jar on disposable, localhost-only Fabric 26.4 servers.

Usage: python3 scripts/smoke_server.py --accept-eula [phase ...]

Phases: core density locksmith sentinel upgrade luckperms release (default: all, in that order).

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
TESTKIT_JAR = ROOT / "build/testmod/sphinx-testkit-1.0.0.jar"
LUCKPERMS_URL = "https://cdn.modrinth.com/data/Vebnzrzj/versions/PAvmRw2e/LuckPerms-Fabric-5.5.95.jar"
# All HTTP(S) clients in the JVM (JDA, OkHttp, Mojang services) get a proxy on a closed port.
OFFLINE_NETWORK = ["-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=9", "-Dhttps.proxyHost=127.0.0.1",
                   "-Dhttps.proxyPort=9", "-Dhttp.nonProxyHosts=", "-DsocksProxyHost=127.0.0.1", "-DsocksProxyPort=9"]
SEED = 123
# Test servers never see real credentials: Sentinel reads its bot token from SENTINEL_TOKEN.
TEST_ENV = {k: v for k, v in os.environ.items() if not k.startswith("SENTINEL_")}
RESULTS = []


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
        (self.dir / "config/sphinx").mkdir(parents=True, exist_ok=True)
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

    def modules(self, locksmith=True, sentinel=True, density=True):
        (self.dir / "config/sphinx/sphinx.toml").write_text(
            f"[modules]\nlocksmith = {str(locksmith).lower()}\nsentinel = {str(sentinel).lower()}\n"
            f"density = {str(density).lower()}\n")

    def path(self, relative):
        return self.dir / relative

    def start(self, jvm=(), expect_boot=True):
        self.lines = []
        self.events = queue.Queue()
        self.process = subprocess.Popen(
            [JAVA, "-Xmx2G", *OFFLINE_NETWORK, *jvm, "-jar", str(CACHE / "fabric-server-launch.jar"), "nogui"],
            cwd=self.dir, env=TEST_ENV, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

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

    def send(self, command):
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def cmd(self, command, pattern, timeout=60):
        self.send(command)
        return self.wait_for(pattern, timeout)

    def testkit(self, phase, scenario, timeout=180):
        start = len(self.lines)
        self.send(f"sphinxtest {scenario}")
        self.wait_for(rf"SPHINXTEST DONE {scenario} failures=", timeout)
        output = self.lines[start:]
        for line in output:
            match = re.search(r"SPHINXTEST (PASS|FAIL) (.*)", line)
            if match:
                record(phase, match.group(2), match.group(1) == "PASS", match.group(2))
        if any("SPHINXTEST FAIL" in line for line in output):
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


def sentinel_config(guild="123456789012345678", bans=True, extra=""):
    """Fake credentials. The token is not a real Discord token and the network to Discord is blocked."""
    return f"""[discord]
token = "sphinx-smoke-test-token"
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


def vanilla_join(port, name):
    """Joins like an unmodified client: no Fabric channels, no mod registries. Returns once in play state."""
    with socket.create_connection(("127.0.0.1", port), timeout=30) as sock:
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
        while True:  # play
            packet_id, body = conn.read()
            if packet_id == 33:
                raise ConnectionError("kicked: " + body.read().decode(errors="replace"))
            if packet_id == 51:
                return True
            if packet_id == 46:
                conn.send(28, body.read(8))


# --- Phases --------------------------------------------------------------------------------------

def phase_core():
    phase = "core"
    server = Server("core", modules=dict(locksmith=False, sentinel=False, density=False)).start()
    expect(phase, "every module reports disabled at startup",
           all(re.search(rf"Module {m} is disabled", server.log) for m in ("locksmith", "sentinel", "density")))
    for module in ("locksmith", "sentinel", "density"):
        server.cmd("sphinx modules", rf"{module}: disabled")
    record(phase, "/sphinx modules lists disabled modules", True)
    server.cmd("sphinx", r"Sphinx Kit " + re.escape(PROPS["version"]))
    server.cmd("sphinx status", r"density: disabled")
    for command in ("ls sell 1 minecraft:dirt", "ayd list", "sban Steve 1 test", "sentinel reload"):
        server.cmd(command, r"Unknown or incomplete command|Incorrect argument")
    record(phase, "disabled modules register no commands", True)
    expect(phase, "density leaves world generation alone", "ore families" not in server.log)
    expect(phase, "sentinel creates no database when disabled", not server.path("config/sentinel/sentinel.db").exists())
    expect(phase, "disabled modules write no settings files",
           not any(server.path(f"config/sphinx/{n}.toml").exists() for n in ("locksmith", "sentinel", "density")))

    # A change to the module switches waits for a restart.
    server.modules(locksmith=True, sentinel=False, density=False)
    server.cmd("sphinx reload", r"sphinx.toml: ok")
    server.cmd("sphinx modules", r"locksmith: disabled \(enabled after restart\)")
    record(phase, "switch changes are reported as pending restart", True)
    server.path("config/sphinx/sphinx.toml").write_text("[modules]\nlocksmith = maybe\n")
    server.cmd("sphinx reload", r"sphinx.toml: line 2, column \d+: .*kept the last valid settings")
    server.cmd("sphinx status", r"sphinx.toml: line 2, column \d+: .*\(using the last valid settings\)")
    server.cmd("sphinx modules", r"locksmith: disabled \(enabled after restart\)")
    record(phase, "invalid sphinx.toml on reload keeps the last valid settings", True)
    server.testkit(phase, "touch")
    server.clean_shutdown(phase, "all modules off")
    expect(phase, "switched-off Locksmith writes no world data", not server.path("world/data/locksmith").exists())

    bad = Server("core-invalid", modules=None)
    bad.path("config/sphinx/sphinx.toml").write_text("[modules]\nshops = true\n")
    bad.start(expect_boot=False)
    code = bad.wait_exit()
    # The launcher logs the failed entrypoint and exits with 0, so check that the server never finished starting.
    expect(phase, "invalid sphinx.toml stops startup with a clear error",
           "Done (" not in bad.log and re.search(r"sphinx.toml is invalid: unknown module \"shops\"", bad.log), f"exit {code}")


def ore_count(server):
    output = server.testkit("density", "ores", timeout=600)
    match = next(re.search(r"diamond=(\d+)", line) for line in output if "SPHINXTEST ORES" in line)
    return int(match.group(1))


def phase_density():
    phase = "density"
    counts = {}

    vanilla = Server("density", modules=dict(locksmith=False, sentinel=False, density=False)).start()
    counts["disabled"] = ore_count(vanilla)
    vanilla.clean_shutdown(phase, "density disabled")

    server = Server("density", modules=dict(locksmith=False, sentinel=False, density=True))
    config = server.path("config/sphinx/density.toml")
    server.start()
    expect(phase, "default config generates no overrides",
           re.search(r"discovered [1-9]\d* ore families and generated 0 placed feature overrides", server.log))
    counts["default"] = ore_count(server)
    server.cmd("ayd list", r"no ore density overrides are configured")
    server.clean_shutdown(phase, "density default")

    shutil.rmtree(server.path("world"))
    config.write_text('[ores]\n"minecraft:diamond_ore" = 0.0\n"minecraft:deepslate_diamond_ore" = 0.0\n')
    server.start()
    expect(phase, "zero multiplier generates overrides",
           re.search(r"discovered [1-9]\d* ore families and generated [1-9]\d* placed feature overrides", server.log))
    counts["zero"] = ore_count(server)
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.0")
    server.cmd("ayd set minecraft:diamond_ore 0.5", r"Configuration saved")
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.0 -> 0\.5")
    server.cmd("sphinx status", r"1 ore families change after a restart")
    record(phase, "/ayd and /sphinx status report the pending change", True)
    expect(phase, "/ayd set writes the whole family", tomllib.loads(config.read_text())["ores"] ==
           {"minecraft:diamond_ore": 0.5, "minecraft:deepslate_diamond_ore": 0.5})
    server.clean_shutdown(phase, "density zero")

    shutil.rmtree(server.path("world"))
    server.start()
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.5")
    record(phase, "restart applies the pending multiplier", True)
    counts["reduced"] = ore_count(server)
    server.cmd("ayd set minecraft:diamond_ore NaN", r"multiplier must be a finite number")
    config.write_text('[ores]\n"minecraft:diamond_ore" = "lots"\n')
    server.cmd("sphinx reload", r"density: density.toml: minecraft:diamond_ore: Multiplier must be a number, kept the last valid settings")
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.5")
    record(phase, "invalid density.toml on reload keeps the last valid settings", True)
    server.cmd("ayd reset all", r"reset all ore overrides")
    expect(phase, "reset all clears the file", tomllib.loads(config.read_text())["ores"] == {})
    server.clean_shutdown(phase, "density reduced")

    shutil.rmtree(server.path("world"))
    config.write_text('[ores]\n"minecraft:diamond_ore" = 2.5\n"minecraft:deepslate_diamond_ore" = 2.5\n')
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

    vanilla_again = Server("density", modules=dict(locksmith=False, sentinel=False, density=False)).start()
    counts["disabled_after"] = ore_count(vanilla_again)
    vanilla_again.clean_shutdown(phase, "density disabled again")
    expect(phase, "disabling density restores vanilla generation", counts["disabled_after"] == base, str(counts))


def phase_locksmith():
    phase = "locksmith"
    server = Server("locksmith", modules=dict(locksmith=True, sentinel=False, density=False))
    write_usercache(server, ["Owner", "Buyer"])
    server.start()
    expect(phase, "locksmith.toml created with defaults", "default_spawn_radius = 100" in server.path("config/sphinx/locksmith.toml").read_text())
    server.testkit(phase, "create")
    server.testkit(phase, "purchase")
    server.cmd("sphinx status", r"shops: 2")
    server.cmd("ls region list", r"Region enforcement: true")
    server.clean_shutdown(phase, "locksmith alone")

    server.start()
    server.testkit(phase, "persisted")
    server.testkit(phase, "regions")
    server.testkit(phase, "legacyitem")
    server.cmd("ls region spawnradius 64", r"Spawn radius set to 64")
    server.cmd("ls region enforce false", r"Region enforcement set to false")
    server.path("config/sphinx/locksmith.toml").write_text("[shops]\ndefault_spawn_radius = -5\n")
    server.cmd("sphinx reload", r"locksmith: locksmith.toml: shops.default_spawn_radius must be .*kept the last valid settings")
    record(phase, "invalid locksmith.toml on reload keeps the last valid settings", True)
    server.path("config/sphinx/locksmith.toml").write_text("[shops]\ndefault_spawn_radius = 100\n")
    server.clean_shutdown(phase, "locksmith restart")

    server.modules(locksmith=False, sentinel=False, density=False)
    server.start()
    server.testkit(phase, "disabled")
    server.clean_shutdown(phase, "locksmith disabled")

    # A Locksmith that fails to start must still keep shop chests closed.
    server.modules(locksmith=True, sentinel=False, density=False)
    server.path("config/sphinx/locksmith.toml").write_text("[shops]\ndefault_spawn_radius = -1\n")
    server.start()
    server.cmd("sphinx modules", r"locksmith: failed")
    server.testkit(phase, "protected")
    server.path("config/sphinx/locksmith.toml").write_text("[shops]\ndefault_spawn_radius = 100\n")
    server.clean_shutdown(phase, "locksmith failed to start")

    server.modules(locksmith=True, sentinel=False, density=False)
    server.start()
    server.cmd("ls region list", r"Region enforcement: false")
    server.cmd("ls region list", r"Spawn radius: 64")
    record(phase, "region settings survive restarts", True)
    server.testkit(phase, "remove")
    server.cmd("sphinx status", r"shops: \d+")
    server.clean_shutdown(phase, "locksmith re-enabled")


def phase_sentinel():
    phase = "sentinel"
    server = Server("sentinel", modules=dict(locksmith=False, sentinel=True, density=False))
    write_sentinel_fixture(server)
    server.path("config/sphinx/sentinel.toml").write_text(sentinel_config())
    server.start()
    server.cmd("sphinx status", r"discord: (not connected|connecting|attempting|logging|waiting|initializing|failed|login)")
    record(phase, "Discord outage is reported without secrets", "sphinx-smoke-test-token" not in server.log)
    expect(phase, "expired ban lifted at startup", server.wait_for(r"Ban of Old expired", 30) is not None)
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

    server.path("config/sphinx/sentinel.toml").write_text(sentinel_config(guild="not-a-guild"))
    server.cmd("sentinel reload", r"Config has errors, kept the old settings")
    server.cmd("sphinx reload", r"sentinel: sentinel.toml has errors.*kept the last valid settings")
    server.cmd("sphinx status", r"features: discord=true, whitelist=true, bans=true")
    record(phase, "invalid sentinel.toml on reload keeps the last valid settings", True)
    server.path("config/sphinx/sentinel.toml").write_text(sentinel_config(bans=False))
    server.cmd("sentinel reload", r"Sentinel reloaded")
    server.cmd("sban Steve 1 off", r"Unknown or incomplete command")
    record(phase, "bans feature switch removes /sban", True)
    server.path("config/sphinx/sentinel.toml").write_text(sentinel_config())
    server.cmd("sentinel reload", r"Sentinel reloaded")
    server.cmd("sban Steve 1 linked", r"Banned Steve for 1 days")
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
    legacy_sentinel = (ROOT / "src/main/resources/sentinel-default.toml").read_text()
    legacy_sentinel = re.sub(r"(?s)\n\[features\].*", "\n", legacy_sentinel)
    legacy_sentinel = legacy_sentinel.replace('guild_id = ""', 'guild_id = "123456789012345678"').replace("sban_level = 3", "sban_level = 2")
    server.path("config/sentinel.toml").write_text(legacy_sentinel)
    server.path("config/are-you-dense.toml").write_text('[ores]\n"minecraft:diamond_ore" = 0.25\n"minecraft:deepslate_diamond_ore" = 0.25\n')
    originals = {p: sha(server.path(p)) for p in ("config/sentinel.toml", "config/are-you-dense.toml")}
    shutil.rmtree(server.path("config/sphinx"))
    server.start()
    expect(phase, "sphinx.toml created with every module on", tomllib.loads(server.path("config/sphinx/sphinx.toml").read_text())["modules"]
           == {"locksmith": True, "sentinel": True, "density": True})
    expect(phase, "Sentinel settings imported", tomllib.loads(server.path("config/sphinx/sentinel.toml").read_text())["permissions"]["sban_level"] == 2)
    expect(phase, "Are You Dense settings imported", tomllib.loads(server.path("config/sphinx/density.toml").read_text())["ores"]
           == {"minecraft:diamond_ore": 0.25, "minecraft:deepslate_diamond_ore": 0.25})
    server.cmd("ayd list", r"deepslate_diamond_ore = 0\.25")
    server.cmd("ls region list", r"Region enforcement: false")
    server.cmd("ls region list", r"Spawn radius: 42")
    server.cmd("ls region list", r"market minecraft:overworld -50 -64 -50 to 50 320 50")
    server.cmd("sphinx status", r"shops: 2")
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

    sentinel_file = server.path("config/sphinx/sentinel.toml")
    sentinel_file.write_text(sentinel_file.read_text().replace("max_days = 365", "max_days = 90"))
    density_file = server.path("config/sphinx/density.toml")
    density_file.write_text('[ores]\n"minecraft:diamond_ore" = 3.0\n"minecraft:deepslate_diamond_ore" = 3.0\n')
    server.start()
    server.cmd("ayd list", r"deepslate_diamond_ore = 3\.0")
    server.cmd("sban Alex 91 again", r"A ban can last at most 90 days")
    server.cmd("sphinx status", r"shops: 3")  # two legacy shops plus the one the legacyitem scenario placed
    server.clean_shutdown(phase, "second start after editing new settings")
    expect(phase, "edits to new settings kept on the second start", "max_days = 90" in sentinel_file.read_text())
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
    server = Server("luckperms", modules=dict(locksmith=True, sentinel=True, density=True), extra_mods=[CACHE / "LuckPerms-Fabric.jar"])
    write_usercache(server, ["Owner", "Buyer"])
    server.path("config/sphinx/sentinel.toml").write_text(sentinel_config())
    server.start(jvm=luckperms_libraries(server))
    owner = offline_uuid("Owner")

    def perms():
        output = server.testkit(phase, "perms")
        return dict(re.search(r"PERM Owner (\S+)=(\w+)", line).groups() for line in output if "SPHINXTEST PERM" in line)

    defaults = perms()
    expect(phase, "defaults without grants match vanilla levels", defaults == {
        "sphinx.admin": "false", "sphinx.locksmith.admin": "false", "sphinx.locksmith.sell": "true",
        "sphinx.sentinel.ban": "false", "sphinx.density.edit": "false"}, str(defaults))
    server.cmd(f"lp user {owner} permission set sentinel.command.sban true", r"Set sentinel\.command\.sban to true")
    time.sleep(1)
    expect(phase, "old Sentinel grant allows /sban", perms()["sphinx.sentinel.ban"] == "true")
    server.cmd(f"lp user {owner} permission set sphinx.sentinel.ban false", r"Set sphinx\.sentinel\.ban to false")
    time.sleep(1)
    expect(phase, "new node overrides the old grant", perms()["sphinx.sentinel.ban"] == "false")
    server.cmd(f"lp user {owner} permission unset sphinx.sentinel.ban", r"Unset sphinx\.sentinel\.ban")
    server.cmd(f"lp user {owner} permission set sentinel.command.sban false", r"Set sentinel\.command\.sban to false")
    time.sleep(1)
    expect(phase, "old Sentinel denial still denies", perms()["sphinx.sentinel.ban"] == "false")
    for node in ("sphinx.locksmith.admin", "sphinx.density.edit", "sphinx.admin"):
        server.cmd(f"lp user {owner} permission set {node} true", rf"Set {re.escape(node)} to true")
    time.sleep(1)
    granted = perms()
    expect(phase, "new nodes grant access", all(granted[n] == "true" for n in ("sphinx.locksmith.admin", "sphinx.density.edit", "sphinx.admin")), str(granted))
    server.cmd(f"lp user {owner} permission set sphinx.locksmith.sell false", r"Set sphinx\.locksmith\.sell to false")
    time.sleep(1)
    expect(phase, "new node denies a default grant", perms()["sphinx.locksmith.sell"] == "false")
    server.clean_shutdown(phase, "with LuckPerms")


def make_stub_mod(mod_id, name):
    path = WORK / "stubs" / f"{mod_id}-stub.jar"
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as jar:
        jar.writestr("fabric.mod.json", json.dumps({"schemaVersion": 1, "id": mod_id, "version": "1.0.0", "name": name,
                                                     "environment": "*", "depends": {"minecraft": "~26.4"}}))
    return path


def phase_release():
    phase = "release"
    server = Server("release", modules=dict(locksmith=True, sentinel=True, density=True))
    write_sentinel_fixture(server)
    server.path("config/sphinx/sentinel.toml").write_text(sentinel_config())
    server.path("config/sphinx/density.toml").write_text('[ores]\n"minecraft:diamond_ore" = 0.5\n"minecraft:deepslate_diamond_ore" = 0.5\n')
    server.start()
    for module in ("locksmith", "sentinel", "density"):
        server.cmd("sphinx modules", rf"{module}: enabled")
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

    vanilla = Server("release-vanilla", modules=dict(locksmith=False, sentinel=False, density=False), testkit=False)
    write_usercache(vanilla, ["VanillaBot"])
    vanilla.start()
    vanilla.cmd("whitelist add VanillaBot", r"Added VanillaBot to the whitelist")
    vanilla_join(vanilla.port, "VanillaBot")
    vanilla.wait_for(r"VanillaBot joined the game", 30)
    record(phase, "vanilla client joins with every module off", True)
    vanilla.clean_shutdown(phase, "all modules off")

    lp = Server("release-luckperms", modules=dict(locksmith=True, sentinel=True, density=True), testkit=False,
                extra_mods=[CACHE / "LuckPerms-Fabric.jar"])
    lp.path("config/sphinx/sentinel.toml").write_text(sentinel_config())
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
          "upgrade": phase_upgrade, "luckperms": phase_luckperms, "release": phase_release}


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
