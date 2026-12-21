#!/usr/bin/env python3
"""Build and run a persistent, localhost-only Sphinx Kit server."""

import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "run/local-server"
CACHE = ROOT / "run/cache"


def download(url, target):
    if target.exists():
        return
    target.parent.mkdir(parents=True, exist_ok=True)
    temporary = target.with_suffix(".part")
    print(f"Downloading {target.name}", flush=True)
    try:
        with urllib.request.urlopen(url, timeout=120) as response, temporary.open("wb") as output:
            shutil.copyfileobj(response, output)
        temporary.replace(target)
    finally:
        temporary.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--accept-eula", action="store_true", help="accept https://aka.ms/MinecraftEULA")
    parser.add_argument("--prepare-only", action="store_true", help="install files without starting the server")
    parser.add_argument("--skip-build", action="store_true", help="use the existing build/libs jar")
    args = parser.parse_args()
    java = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if os.environ.get("JAVA_HOME") else "java"
    result = subprocess.run([java, "-version"], capture_output=True, text=True, check=True)
    version = re.search(r'version "(\d+)', result.stderr + result.stdout)
    if not version or int(version[1]) < 25:
        parser.error("Java 25+ is required. Set JAVA_HOME to its installation directory.")
    properties = dict(line.split("=", 1) for line in (ROOT / "gradle.properties").read_text().splitlines()
                      if "=" in line and not line.startswith("#"))
    if not args.skip_build:
        subprocess.run([str(ROOT / "gradlew"), "build", "--console=plain"], cwd=ROOT, check=True)
    jar = ROOT / f"build/libs/sphinx-kit-{properties['version']}.jar"
    if not jar.is_file():
        parser.error(f"Missing {jar}. Run again without --skip-build.")
    api = properties["fabric_api_version"]
    minecraft = properties["minecraft_version"]
    loader = properties["loader_version"]
    launcher = CACHE / f"fabric-server-{minecraft}-{loader}-1.1.2.jar"
    fabric_api = CACHE / f"fabric-api-{api}.jar"
    download(f"https://meta.fabricmc.net/v2/versions/loader/{minecraft}/{loader}/1.1.2/server/jar", launcher)
    download(f"https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/{api}/fabric-api-{api}.jar", fabric_api)
    mods = SERVER / "mods"
    mods.mkdir(parents=True, exist_ok=True)
    # Stable filenames replace our own jars without touching any extra test mods.
    shutil.copy2(jar, mods / "sphinx-kit.jar")
    shutil.copy2(fabric_api, mods / "fabric-api.jar")
    settings = SERVER / "server.properties"
    if not settings.exists():
        settings.write_text("server-ip=127.0.0.1\nserver-port=25565\nonline-mode=true\n"
                            "white-list=false\ngamemode=creative\ndifficulty=normal\n"
                            "view-distance=8\nsimulation-distance=5\n"
                            "motd=Sphinx Kit local test server\n")
    config = SERVER / "config/sphinx-kit/sphinx-kit.toml"
    if not config.exists():
        config.parent.mkdir(parents=True, exist_ok=True)
        config.write_text("[sentinel.discord]\nenabled = false\n\n"
                          "[sentinel.whitelist]\nenabled = false\n")
    eula = SERVER / "eula.txt"
    if args.accept_eula:
        eula.write_text("eula=true\n")
    elif not eula.exists():
        eula.write_text("# Accept https://aka.ms/MinecraftEULA before starting.\neula=false\n")
    print(f"Server files: {SERVER}", flush=True)
    if args.prepare_only:
        return
    if "eula=true" not in eula.read_text().splitlines():
        parser.error("Accept the Minecraft EULA by running with --accept-eula before starting.")
    print(f"Join Minecraft {minecraft} at localhost:25565. Type stop to save and exit.", flush=True)
    os.chdir(SERVER)
    os.execvp(java, [java, "-Xms1G", "-Xmx2G", "-jar", str(launcher), "nogui"])


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
