#!/usr/bin/env bash
set -euo pipefail

# Build upstream in isolation so local edits and branches stay untouched.
repo_url="https://github.com/IDontCaramel/Sphinx-Kit.git"
project_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
output_dir="$project_root/build/latest"

command -v git >/dev/null || { echo "Git is required." >&2; exit 1; }
java_cmd="java"
if [[ -n "${JAVA_HOME:-}" ]]; then
    java_cmd="$JAVA_HOME/bin/java"
fi
if ! java_version="$("$java_cmd" -version 2>&1)"; then
    echo "Java could not start. Set JAVA_HOME to a JDK 25+ installation." >&2
    exit 1
fi
if [[ ! "$java_version" =~ version[[:space:]]+\"([0-9]+) ]] || (( BASH_REMATCH[1] < 25 )); then
    echo "JDK 25 or newer is required. Set JAVA_HOME to its installation directory." >&2
    exit 1
fi

work_dir="$(mktemp -d)"
trap 'rm -rf -- "$work_dir"' EXIT

git clone --depth 1 -- "$repo_url" "$work_dir/source"
commit="$(git -C "$work_dir/source" rev-parse HEAD)"
echo "Building Sphinx Kit at $commit"
(
    cd -- "$work_dir/source"
    bash ./gradlew --no-daemon clean build
)

jars=()
for jar in "$work_dir/source/build/libs/"*.jar; do
    [[ -f "$jar" ]] || continue
    case "$jar" in
        *-slim.jar|*-sources.jar|*-javadoc.jar) continue ;;
    esac
    jars+=("$jar")
done
if (( ${#jars[@]} != 1 )); then
    echo "Expected one installable jar, found ${#jars[@]}." >&2
    exit 1
fi
mkdir -p -- "$output_dir"
cp -- "${jars[0]}" "$output_dir/sphinx-kit.jar.tmp"
mv -- "$output_dir/sphinx-kit.jar.tmp" "$output_dir/sphinx-kit.jar"
printf 'Built %s\nSaved to %s/sphinx-kit.jar\n' "$commit" "$output_dir"
