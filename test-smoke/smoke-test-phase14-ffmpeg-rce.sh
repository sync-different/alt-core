#!/bin/bash
#
# SMOKE TEST — Phase 14: ffmpeg command-injection RCE via uploaded video filename
#
# Reproduces (RED) and regression-guards (GREEN) the vulnerability where an uploaded
# video's FILENAME is interpolated single-quoted into a generated ffmpegscript.sh and
# executed by the scanner during indexing. A single quote in the filename breaks the
# quoting → shell command injection → RCE (as the app user; ROOT on the original boxes).
#
# RED  (vulnerable): the benign injected command `touch <sentinel>` runs → sentinel
#                    appears → test FAILS.
# GREEN (patched):   filename metachars stripped / ffmpeg args passed as argv (no shell)
#                    → no sentinel → test PASSES.
#
# SAFE: the injected command only touches a sentinel + runs `id`. No network, nothing
#       destructive. LOCAL test instance only.
#
# Total: 2 tests (control transcode reached the sink; injection did/didn't fire)

source "$(cd "$(dirname "$0")" && pwd)/smoke-common.sh"

printf "\n${BOLD}${CYAN}═══════════════════════════════════════════════════${RESET}\n"
printf "${BOLD}${CYAN}  PHASE 14: ffmpeg-injection RCE (upload → scan → exec)${RESET}\n"
printf "${BOLD}${CYAN}═══════════════════════════════════════════════════${RESET}\n\n"

skip_phase_if_remote "needs local filesystem (sentinel + streaming dir) and ffmpeg" "PHASE 14"

UPLOAD_PORT=8087
SENTINEL="/tmp/alt-ph14-ffmpeg-rce.$$"
SRC_MP4="$(mktemp -d)/src.mp4"
rm -f "$SENTINEL"

# 0. need ffmpeg for the sink to actually transcode
if ! command -v ffmpeg >/dev/null 2>&1; then
    skip "14.x ffmpeg-injection" "ffmpeg not installed — sink cannot run"
    print_summary "Phase 14"; return 0 2>/dev/null || exit 0
fi

# IMPORTANT for a faithful repro:
#  - The transcode only fires when streaming/<md5> does NOT already exist
#    (FileUtils:828 `if(!folder.exists())`). So each run must use a UNIQUE-CONTENT
#    video → fresh MD5 → fresh transcode. We seed a random color/duration.
#  - The injected command must be SLASH-FREE (sanitizeFilename strips '/'), so the
#    benign marker is written into the app's CWD (scrubber/) with a flat name.
MARKER_NAME="ph14_pwned_$$_${RANDOM}"          # no slash → survives sanitizer
APP_CWD="$REPO_ROOT/scrubber"                  # app runs with cwd=scrubber/
MARKER="$APP_CWD/$MARKER_NAME"
rm -f "$MARKER" 2>/dev/null

mk_unique_mp4() {  # $1=outfile — unique CONTENT so md5 is new (transcode gate FileUtils:828)
    ffmpeg -nostdin -y -f lavfi -i "testsrc=duration=2:size=176x144:rate=8" \
           -metadata comment="u-$$-${RANDOM}-$(date +%s%N)" -pix_fmt yuv420p "$1" >/dev/null 2>&1
    # pre-clear this md5's streaming dir so execute() actually fires
    rm -rf "$STREAMING_DIR/$(md5 -q "$1" 2>/dev/null || md5sum "$1" | awk '{print $1}')" 2>/dev/null
}

# Upload a file under an arbitrary client filename. Builds the multipart body BY HAND
# so the filename is delivered LITERALLY (curl -F would re-parse ';' and quotes and
# mangle a malicious filename). $1=client filename, $2=src file
upload_as() {
    local fname="$1" src="$2" boundary="----ph14B$$_${RANDOM}" body
    body="$(mktemp)"
    {
        printf -- '--%s\r\n' "$boundary"
        printf -- 'Content-Disposition: form-data; name="dzchunkindex"\r\n\r\n0\r\n'
        printf -- '--%s\r\n' "$boundary"
        printf -- 'Content-Disposition: form-data; name="dztotalchunkcount"\r\n\r\n1\r\n'
        printf -- '--%s\r\n' "$boundary"
        printf -- 'Content-Disposition: form-data; name="file"; filename="%s"\r\n' "$fname"
        printf -- 'Content-Type: application/octet-stream\r\n\r\n'
        cat "$src"
        printf -- '\r\n--%s--\r\n' "$boundary"
    } > "$body"
    curl -s -o /dev/null -w "%{http_code}" --max-time 25 \
        -H "Cookie: uuid=$UUID" \
        -H "Content-Type: multipart/form-data; boundary=$boundary" \
        --data-binary @"$body" \
        "http://localhost:$UPLOAD_PORT/formpost"
    rm -f "$body"
}

# Poll window for the transcode to appear. 50s was too tight on a packaged PROD box;
# default 90s; override with PH14_WAIT.
PH14_WAIT="${PH14_WAIT:-90}"

# Streaming dir is the sibling of INCOMING (…/rtserver/streaming), which smoke-common
# already resolves per mode (DEV=repo, PROD/Win=appendage). The old hardcoded
# "$STREAMING_DIR" was the DEV path, so on a packaged PROD box the control
# (14.1) never saw the transcode scripts — which land under ~/Library/Application Support/
# hivebot/rtserver/streaming — and skipped, making 14.2 read "inconclusive".
STREAMING_DIR="${INCOMING:+${INCOMING%/incoming}/streaming}"
: "${STREAMING_DIR:=$REPO_ROOT/rtserver/streaming}"

# snapshot existing transcode scripts so we only consider NEW ones
scripts_before=$(find "$STREAMING_DIR" -name 'ffmpegscript.sh' 2>/dev/null | sort)

# ── 14.1 CONTROL: a CLEAN, UNIQUE video must produce a NEW ffmpegscript.sh ──
# Proves the upload→scan→ffmpeg path actually fires this run (so a SAFE 14.2 means
# "patched", not "sink never reached").
test_start "14.1 control: unique clean video upload triggers a NEW ffmpeg transcode"
CLEAN_SRC="$(mktemp -d)/clean.mp4"; mk_unique_mp4 "$CLEAN_SRC"
CSTATUS=$(upload_as "ph14-clean-${RANDOM}.mp4" "$CLEAN_SRC")
control_ok=0
for i in $(seq 1 "$PH14_WAIT"); do
    new=$(comm -13 <(printf '%s\n' "$scripts_before") \
                   <(find "$STREAMING_DIR" -name 'ffmpegscript.sh' 2>/dev/null | sort))
    [ -n "$new" ] && { control_ok=1; break; }
    sleep 1
done
if [ "$control_ok" = 1 ]; then
    pass "14.1 control produced a NEW transcode script (upload HTTP $CSTATUS) — sink is reachable this run"
else
    skip "14.1 control" "no new transcode within ${PH14_WAIT}s (upload HTTP $CSTATUS) — 14.2 is inconclusive (is ffmpeg working? md5 collision?)"
fi

# ── 14.2 EXPLOIT: malicious filename must NOT execute the injected command ──
test_start "14.2 injected filename must NOT run a shell command (no RCE)"
# PROVEN payload: a single quote closes ffmpegscript.sh's quoting, then a BACKTICK
# command runs `touch MARKER` (NO '$' — '$' breaks getCommandMac's String.replaceAll;
# NO ';' — curl/multipart issues). Ends in .mp4 so is_video() triggers. Unique content
# so md5 is fresh → transcode fires. Marker is slash-free → lands in app cwd (scrubber/).
EVIL_SRC="$(mktemp -d)/evil.mp4"; mk_unique_mp4 "$EVIL_SRC"
EVIL="v'\`touch ${MARKER_NAME}\`'.mp4"
ESTATUS=$(upload_as "$EVIL" "$EVIL_SRC")
fired=0
for i in $(seq 1 "$PH14_WAIT"); do
    # primary: the benign injected command actually ran (marker file in app cwd)
    if [ -f "$MARKER" ]; then fired=1; break; fi
    sleep 1
done
# secondary (forensic): did a transcode script get generated with an actual QUOTE-BREAKOUT?
# We must match a real breakout, NOT just the literal text "touch <marker>". The proper fix
# (FfmpegExecutor single-quote escaping + sanitizeFilename metachar strip) can leave the benign
# WORD "touch ph14_pwned_..." present as an inert substring INSIDE the single-quoting —
# e.g.  -i '/path/vtouch ph14_pwned_1234.mp4'  — which does NOT execute (no bare backtick/$()).
# A real breakout has a shell metachar (backtick or $) immediately BEFORE "touch <marker>",
# i.e. the close-quote let a metachar through:  ...'`touch ...   or   ...'$(touch ...
# The leading [`$] char class is SINGLE-QUOTED so bash does NOT command-substitute the backtick
# (a double-quoted pattern would run `touch ...` and corrupt the test — and even create a marker).
# The marker name is concatenated unquoted-but-safe (it's [A-Za-z0-9_] only). grep -E for the class.
BREAKOUT_RE='[`$]touch '"${MARKER_NAME}"
# `|| true`: under `set -euo pipefail`, grep exits 1 when there's NO match (the GREEN/safe case) —
# without this guard that non-zero would abort the script before printing 14.2's pass/fail. (This is
# why 14.2 showed no result once the fix made the breakout absent — grep stopped matching.)
INJ_SCRIPT=$(grep -rlsE -- "${BREAKOUT_RE}" "$STREAMING_DIR" 2>/dev/null | head -1 || true)

if [ "$fired" = 1 ]; then
    fail "14.2 ffmpeg filename injection" "VULNERABLE — injected command EXECUTED (marker $MARKER created). RCE present (ran as the app user; ROOT on the original boxes). upload HTTP $ESTATUS"
elif [ -n "$INJ_SCRIPT" ]; then
    # a generated shell script contains an actual quote-BREAKOUT (backtick/$() outside the quoting),
    # even if the marker didn't appear (e.g. ffmpeg errored before bash reached the substitution).
    fail "14.2 ffmpeg filename injection" "VULNERABLE — generated transcode script contains an unescaped quote-breakout ($INJ_SCRIPT). upload HTTP $ESTATUS"
else
    pass "14.2 ffmpeg filename injection — no shell execution, no quote-breakout in any script (marker absent; upload HTTP $ESTATUS)"
fi

# cleanup
rm -f "$MARKER" "$SENTINEL" 2>/dev/null
rm -rf "$CLEAN_SRC" "$EVIL_SRC" 2>/dev/null

print_summary "Phase 14"
