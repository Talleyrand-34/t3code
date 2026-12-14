#!/usr/bin/env bash
# Reports what a remote box has, so a new one can be wired up without guessing.
#
# Usage: scripts/remote-check.sh
#
# Environment:
#   REMOTE_HOST   the box to inspect, as user@host. Required.
#   REMOTE_KEY    the ssh key. Default: ~/.ssh/localinfra
#   REMOTE_DIR    the project directory on the box. Default: /root/t3build
#   REMOTE_SDK    the Android SDK path to look for. Empty means /root/Android/Sdk.

set -euo pipefail

remote=${REMOTE_HOST:-}
key=${REMOTE_KEY:-$HOME/.ssh/localinfra}
dir=${REMOTE_DIR:-/root/t3build}
sdk=${REMOTE_SDK:-/root/Android/Sdk}

if [ -z "$remote" ]; then
  cat >&2 <<'EOF'
REMOTE_HOST is not set. Name the box to inspect:

    REMOTE_HOST=root@<box> make remote-check
EOF
  exit 2
fi

echo "the box: $remote"
ssh -i "$key" -o ConnectTimeout=30 -o BatchMode=yes -o LogLevel=ERROR "$remote" bash -s -- "$dir" "$sdk" <<'REMOTE'
dir=$1
sdk=$2

echo "=== the machine ==="
hostname
uptime
echo "cpus: $(nproc)"
free -h | head -2
df -h / | tail -1

echo "=== the toolchain ==="
echo "node:   $(command -v node || echo none) $(node -v 2>/dev/null)"
echo "java:   $(command -v java || echo none) $(java -version 2>&1 | head -1)"
echo "gradle: $(command -v gradle || echo none)"

echo "=== the Android SDK ==="
if [ -d "$sdk" ]; then
  echo "SDK: $sdk"
  echo "platforms: $(ls "$sdk/platforms" 2>/dev/null | tr '\n' ' ')"
  echo "build-tools: $(ls "$sdk/build-tools" 2>/dev/null | tr '\n' ' ')"
  echo "licenses: $(ls "$sdk/licenses" 2>/dev/null | tr '\n' ' ')"
else
  echo "no SDK at $sdk"
  ls -d /root/Android/Sdk /opt/android-sdk /usr/lib/android-sdk 2>/dev/null
fi

echo "=== the project directory ==="
if [ -d "$dir" ]; then
  echo "project: $dir"
  ls "$dir" | head -20
  du -sh "$dir" 2>/dev/null
else
  echo "no project directory at $dir"
fi
REMOTE
