#!/usr/bin/env bash
# Checks that the APK that came back from a build box is whole.
#
# A box under load can write an APK that is a valid archive at the start and
# truncated at the end, and a truncated APK installs nowhere and says nothing
# about why. The copy that arrives here is compared with the one on the box, so
# a broken build is named as broken instead of failing later on a phone.
#
# Usage: scripts/verify-apk.sh <local apk> <remote host> <ssh key> <remote apk>

set -euo pipefail

apk=${1:?usage: verify-apk.sh <local apk> <remote host> <ssh key> <remote apk>}
host=${2:?usage: verify-apk.sh <local apk> <remote host> <ssh key> <remote apk>}
key=${3:?usage: verify-apk.sh <local apk> <remote host> <ssh key> <remote apk>}
remote=${4:?usage: verify-apk.sh <local apk> <remote host> <ssh key> <remote apk>}

if [ ! -s "$apk" ]; then
  echo "the APK that came back is empty" >&2
  exit 1
fi

if ! unzip -t "$apk" > /dev/null 2>&1; then
  echo "the APK that came back is a broken archive" >&2
  echo "The build on $host wrote it badly; build it again." >&2
  exit 1
fi

local_sum=$(md5sum "$apk" | cut -d' ' -f1)
remote_sum=$(ssh -i "$key" -o ConnectTimeout=30 -o BatchMode=yes -o LogLevel=ERROR "$host" \
  "md5sum '$remote' 2>/dev/null | cut -d' ' -f1")

if [ "$local_sum" != "$remote_sum" ]; then
  echo "the APK that came back is not the one the box built" >&2
  echo "local $local_sum, remote $remote_sum" >&2
  exit 1
fi

echo "the APK is whole: $local_sum"
