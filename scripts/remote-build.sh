#!/usr/bin/env bash
# Runs a job on a remote box and waits for it.
#
# The remote is whoever `REMOTE_HOST` names — a build box with an Android SDK, the CI runner,
# whatever is there. Nothing is hard-coded: a hard-coded host that is gone costs every caller a
# two-minute ssh timeout before it says so.
#
# A foreground ssh dies with the ssh session that carried it, so the job runs on the remote under nohup
# and this script polls its log until the job says how it ended. The job survives a lost session: the log
# stays on the remote.
#
# Every ssh call is capped. A box that takes the tcp connection and never sends a banner (a wedged
# sshd) would hang the caller for ever, and a job that dies without writing its exit line would be
# polled for ever. Both end in a clear error instead.
#
# Usage: scripts/remote-build.sh <name> <command>
#   <name>    the log's name on the remote box (/root/<name>-build.log)
#   <command> the build command, run in the project directory on the remote box
#
# Environment:
#   REMOTE_HOST           the box to build on, as user@host. Required.
#   REMOTE_KEY            the ssh key. Default: ~/.ssh/localinfra
#   REMOTE_DIR            the project directory on the box. Default: /root/t3build
#   REMOTE_TIMEOUT        the cap on one ssh call, in seconds. Default: 30
#   REMOTE_BUILD_TIMEOUT  the cap on the whole job, in seconds. Default: 7200

set -euo pipefail

name=${1:?usage: remote-build.sh <name> <command>}
command=${2:?usage: remote-build.sh <name> <command>}

remote=${REMOTE_HOST:-}
key=${REMOTE_KEY:-$HOME/.ssh/localinfra}
dir=${REMOTE_DIR:-/root/t3build}
timeout=${REMOTE_TIMEOUT:-30}
job_timeout=${REMOTE_BUILD_TIMEOUT:-7200}
log=/root/$name-build.log

if [ -z "$remote" ]; then
  cat >&2 <<'EOF'
No remote to build on.

REMOTE_HOST is not set. Name the box that has the Android SDK:

    REMOTE_HOST=root@<box> REMOTE_SDK=/root/Android/Sdk make apk-remote

Or build here instead — the local twin needs no remote:

    make apk
EOF
  exit 2
fi

# The command travels inside a single-quoted `bash -c` on the remote, so it cannot carry a quote itself.
case "$command" in
  *"'"*)
    echo "The remote command must not contain a single quote." >&2
    exit 2
    ;;
esac

# One ssh call, capped: the cap is what turns a wedged box into an error instead of a hang.
remote_ssh() {
  timeout "$timeout" ssh -i "$key" -o ConnectTimeout="$timeout" -o BatchMode=yes -o LogLevel=ERROR "$remote" "$@"
}

# Say so at once when the box is gone, rather than after the ssh timeout that says the same thing.
if ! remote_ssh true 2>/dev/null; then
  echo "The remote $remote did not answer within ${timeout}s." >&2
  echo "It may be gone or wedged; the local twin needs no remote." >&2
  exit 1
fi

# The job writes its own log, so the ssh call returns at once.
#
# The job is started inside a subshell with all three of its streams detached.
# A background job that keeps the channel's stdout open holds the ssh session
# open until it finishes, so the client waits for the whole build instead of
# returning at once — and the cap below then kills the call that was meant to
# start it.
if ! remote_ssh "cd $dir && rm -f $log && (nohup bash -c '$command > $log 2>&1; echo EXIT=\$? >> $log' </dev/null >/dev/null 2>&1 &) && echo started" >/dev/null; then
  echo "Could not start the job on $remote." >&2
  exit 1
fi

deadline=$(( $(date +%s) + job_timeout ))
while :; do
  status=$(remote_ssh "grep -h '^EXIT=' $log 2>/dev/null || true" || true)
  if [ -n "$status" ]; then
    remote_ssh "tail -n 30 $log 2>/dev/null || true" || true
    code=${status##*EXIT=}
    echo "remote build $name: exit $code"
    [ "$code" = "0" ] || exit 1
    exit 0
  fi
  if [ "$(date +%s)" -ge "$deadline" ]; then
    echo "remote build $name: still running after ${job_timeout}s" >&2
    remote_ssh "tail -n 30 $log 2>/dev/null || true" || true
    echo "the log is at $remote:$log" >&2
    exit 1
  fi
  sleep 15
done
