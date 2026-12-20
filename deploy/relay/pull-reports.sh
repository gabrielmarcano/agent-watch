#!/usr/bin/env bash
# Pull (or clear) private mobile bug reports stored on the relay VPS into
# .scratch/bug-reports/ (git-ignored) so a local coding session can inspect
# report.json and any attached screenshots/videos directly.
#
# Usage:
#   deploy/relay/pull-reports.sh [<ssh-target>]
#   deploy/relay/pull-reports.sh --clear [<report-id>] [<ssh-target>]
#   make pull-reports
#   make clear-reports [REPORT=<id>]
set -euo pipefail

MODE="pull"
CLEAR_ID=""
VPS=""

while [ $# -gt 0 ]; do
	case "$1" in
	--clear)
		MODE="clear"
		if [ $# -ge 2 ] && [ "${2#-}" = "$2" ]; then
			# Peek: if 3+ args remain or $2 looks like a report id (hex/timestamp), treat as id.
			if echo "$2" | grep -Eq '^[0-9]{8}T[0-9]{6}Z-[0-9a-f]+$|^[0-9a-f]{8}$'; then
				CLEAR_ID="$2"
				shift
			fi
		fi
		;;
	-h | --help)
		sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'
		exit 0
		;;
	*)
		VPS="$1"
		;;
	esac
	shift
done

REPO="$(cd "$(dirname "$0")/../.." && pwd)"
ENV_FILE="${AW_ENV_FILE:-$REPO/agent-watch.env}"
AWENV="$REPO/tools/config/awenv.sh"

if [ -z "$VPS" ] && [ -f "$ENV_FILE" ]; then
	VPS="$("$AWENV" get "$ENV_FILE" AW_RELAY_SSH 2>/dev/null || true)"
fi
[ -n "$VPS" ] || { echo "pull-reports.sh: set AW_RELAY_SSH in agent-watch.env or pass <ssh-target>" >&2; exit 1; }

if [ -z "${SSH_OPTS:-}" ] && [ -f "$ENV_FILE" ]; then
	SSH_OPTS="$("$AWENV" get "$ENV_FILE" AW_RELAY_SSH_OPTS 2>/dev/null || true)"
fi

# shellcheck disable=SC2206
SSH_ARGS=(${SSH_OPTS:-})
REMOTE_DIR="${AW_DATA_DIR:-/var/lib/agent-watch-relay}/reports"
LOCAL_DIR="$REPO/.scratch/bug-reports"

if [ "$MODE" = "clear" ]; then
	if [ -n "$CLEAR_ID" ]; then
		ssh "${SSH_ARGS[@]}" "$VPS" "rm -rf '${REMOTE_DIR}/'*'${CLEAR_ID}'"
		rm -rf "${LOCAL_DIR}/"*"${CLEAR_ID}"
		echo "cleared report matching ${CLEAR_ID}"
	else
		ssh "${SSH_ARGS[@]}" "$VPS" "rm -rf '${REMOTE_DIR}/'* && mkdir -p '${REMOTE_DIR}'"
		rm -rf "${LOCAL_DIR}"
		echo "cleared all bug reports on relay and locally"
	fi
	exit 0
fi

mkdir -p "$LOCAL_DIR"
REMOTE_LIST="$(ssh "${SSH_ARGS[@]}" "$VPS" "ls -1 '${REMOTE_DIR}' 2>/dev/null | grep -v '^\.' || true")"
if [ -z "$REMOTE_LIST" ]; then
	echo "no bug reports on relay"
	exit 0
fi

if command -v rsync >/dev/null 2>&1 && ssh "${SSH_ARGS[@]}" "$VPS" "command -v rsync >/dev/null 2>&1"; then
	rsync -az -e "ssh ${SSH_OPTS:-}" "${VPS}:${REMOTE_DIR}/" "${LOCAL_DIR}/" --exclude='.tmp-*'
else
	ssh "${SSH_ARGS[@]}" "$VPS" "tar -C '${REMOTE_DIR}' --exclude='.tmp-*' -czf - ." | tar -C "${LOCAL_DIR}" -xzf -
fi

echo "Bug reports in ${LOCAL_DIR}:"
for dir in "${LOCAL_DIR}"/*/; do
	[ -d "$dir" ] || continue
	json="${dir}report.json"
	[ -f "$json" ] || continue
	python3 -c '
import json, sys, os
with open(sys.argv[1]) as f:
    d = json.load(f)
name = os.path.basename(os.path.dirname(sys.argv[1]))
note = (d.get("note") or "").replace("\n", " ")
if len(note) > 90:
    note = note[:87] + "..."
atts = len(d.get("attachments") or [])
print(f"  {name}  [{atts} file(s)]  {note}")
' "$json"
done
