#!/bin/bash
#
# SMOKE TEST — Phase 19: Folder view "ready to download" hint (SPEC_FOLDER_READY_HINT, #5272)
#
# getfolders-json.fn lists the live filesystem, so a new file shows up at once, but it can only be
# downloaded after the scanner has indexed it. The listing now carries a per-file `ready` flag so uiv5
# can draw a green check on the icon without a per-file call. This phase checks the contract:
#   - a brand-new file is listed immediately with ready:false (and no md5)
#   - the SAME listing call flips it to ready:true once it is indexed
#   - at that moment getfileinfo.fn has the record and getfile.fn serves the bytes, i.e. the badge and
#     the Download button agree
#   - folders are never ready, and every file entry carries a boolean `ready`
#
# The file is dropped straight into a scan root ($MOBILEBACKUP), so the phase needs the server's
# filesystem. Skipped in REMOTE mode. Cleans up after itself.
#
# Total: 4 tests
#

source "$(cd "$(dirname "$0")" && pwd)/smoke-common.sh"

skip_phase_if_remote "needs the server's scan root on this machine" "PHASE 19"

printf "\n${BOLD}${CYAN}═══════════════════════════════════════════════════${RESET}\n"
printf "${BOLD}${CYAN}  PHASE 19: Folder view ready-to-download hint${RESET}\n"
printf "${BOLD}${CYAN}═══════════════════════════════════════════════════${RESET}\n\n"

printf "${BOLD}── Phase 19: getfolders-json.fn ready flag ──${RESET}\n"

INDEX_TIMEOUT="${PHASE19_INDEX_TIMEOUT:-150}"   # seconds to wait for a scan pass + indexing batch
RAND_SUFFIX=$(date +%s)$(printf "%04d" $((RANDOM % 10000)))
TAG="smoke19r${RAND_SUFFIX}"
DROP="$MOBILEBACKUP/$TAG"                        # own subfolder, so the listing is exactly ours
FNAME="$TAG.txt"
BODY="smoke19 ready hint $RAND_SUFFIX"

cleanup() { rm -rf "$DROP"; }
trap cleanup EXIT

list() { curl -s -H "Cookie: uuid=$UUID" "$SERVER/cass/getfolders-json.fn?sFolder=$(urlenc "$DROP")&_t=$RANDOM$RANDOM"; }
# field <listing-json> <entry-name> <key> -> JSON value of that key for that entry, or MISSING
field() {
    python3 -c 'import sys,json
try:
    d=json.loads(sys.argv[1]); e=[x for x in d if x.get("name")==sys.argv[2]]
    print(json.dumps(e[0][sys.argv[3]]) if e and sys.argv[3] in e[0] else "MISSING")
except Exception as ex:
    print("ERR:"+str(ex))' "$1" "$2" "$3"
}

mkdir -p "$DROP/sub"
printf '%s\n' "$BODY" > "$DROP/$FNAME"

# ─── 19.1 a new file is listed at once, not ready ───
test_start "19.1 new file listed immediately with ready:false"
L=$(list)
R=$(field "$L" "$FNAME" ready); M=$(field "$L" "$FNAME" md5)
if [ "$R" = "false" ] && [ "$M" = '""' ]; then
    pass "19.1 new file is in the listing with ready:false and an empty md5"
else
    fail "19.1 new file not-ready" "ready=$R md5=$M listing=$(echo "$L" | head -c 160)"
fi

# ─── 19.2 the same listing call reports it ready once indexed ───
test_start "19.2 file becomes ready:true after indexing (same call, no per-file request)"
READY_AT=""
for i in $(seq 1 "$INDEX_TIMEOUT"); do
    L=$(list)
    if [ "$(field "$L" "$FNAME" ready)" = "true" ]; then READY_AT=$i; break; fi
    wait_msg "Waiting for scan + index" "$i"; sleep 1
done
wait_done
MD5=$(field "$L" "$FNAME" md5 | tr -d '"')
if [ -n "$READY_AT" ] && echo "$MD5" | grep -qE '^[a-f0-9]{32}$'; then
    pass "19.2 ready:true after ~${READY_AT}s, md5 resolved"
else
    fail "19.2 ready flag" "never became ready within ${INDEX_TIMEOUT}s; last=$(echo "$L" | head -c 160)"
fi

# ─── 19.3 ready means the Download button works: file info + bytes ───
test_start "19.3 ready file: getfileinfo.fn has the record and getfile.fn serves it"
if [ -n "$READY_AT" ]; then
    INFO=$(curl -s -H "Cookie: uuid=$UUID" "$SERVER/cass/getfileinfo.fn?md5=$MD5")
    GOT=$(curl -s -H "Cookie: uuid=$UUID" "$SERVER/cass/getfile.fn?sNamer=$MD5")
    if echo "$INFO" | grep -q "\"nickname\": \"$MD5\"" && [ "$GOT" = "$BODY" ]; then
        pass "19.3 file info resolves and the download returns the file's exact bytes"
    else
        fail "19.3 ready but not downloadable" "info=$(echo "$INFO" | head -c 80) body=$(echo "$GOT" | head -c 40)"
    fi
else
    fail "19.3 ready but not downloadable" "file never became ready — can't tell"
fi

# ─── 19.4 folders are never ready; files always carry a boolean ───
test_start "19.4 folder entries are not ready; file entries carry a boolean ready"
L=$(list)
SUB=$(field "$L" "sub" ready)
SHAPE=$(python3 -c 'import sys,json
try:
    d=json.loads(sys.argv[1]); f=[x for x in d if x.get("type")=="file"]
    print("ok" if f and all(isinstance(x.get("ready"),bool) for x in f) else "bad")
except Exception as ex:
    print("ERR:"+str(ex))' "$L")
if [ "$SUB" = "false" ] && [ "$SHAPE" = "ok" ]; then
    pass "19.4 subfolder ready:false; every file entry has a boolean ready"
else
    fail "19.4 ready shape" "sub.ready=$SUB files=$SHAPE"
fi

print_summary "PHASE 19"
