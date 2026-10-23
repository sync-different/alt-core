#!/bin/bash
#
# SMOKE TEST — Phase 18: Admin > Activity, the security activity log + auto-block (epic #3739, #3745)
#
# Every event type the tab depends on is produced and then read back through
# getsecurityactivity-json.fn, with its severity and actor. Auto-block is exercised off and on.
#
# Test client IPs are 203.0.113.18x (TEST-NET-3), sent as CF-Connecting-IP. The server trusts that
# header only from loopback (the tunnel rule, #3127), so a block never hits the machine running the
# tests. The auto-block setting is snapshotted and restored at the end (like phase 15's config).
# LOCAL only: REMOTE mode is refused (it would block the tester's real IP).
#
# Total: 17 tests

source "$(cd "$(dirname "$0")" && pwd)/smoke-common.sh"

printf "\n${BOLD}${CYAN}═══════════════════════════════════════════════════${RESET}\n"
printf "${BOLD}${CYAN}  PHASE 18: Security activity log + auto-block${RESET}\n"
printf "${BOLD}${CYAN}═══════════════════════════════════════════════════${RESET}\n\n"

if $SMOKE_REMOTE; then
    printf "${BOLD}${YELLOW}  PHASE 18: SKIPPED in REMOTE mode${RESET} — its burst tests would block the tester's IP\n\n"
    if [ -n "${SMOKE_TOTALS_FILE:-}" ]; then printf "%s\t0\t0\t0\t0\t0\tPHASE_SKIPPED\n" "Phase 18" >> "$SMOKE_TOTALS_FILE"; fi
    exit 0
fi

D="$SERVER"
X="X-Alt-Request: 1"
T0=$(( $(date +%s) * 1000 - 2000 ))
RAND_SUFFIX=$(date +%s)$(printf "%04d" $((RANDOM % 10000)))
TUSER="phase18_${RAND_SUFFIX}"
TPASS="P18pass!${RAND_SUFFIX}"
IP_ANON=203.0.113.180; IP_FAIL=203.0.113.181; IP_BURST_OFF=203.0.113.182; IP_BURST_ON=203.0.113.183

# events since the phase started, as "sev actor ip port type user|detail" lines
events() {   # events "<query string>"
    curl -s --max-time 15 -H "Cookie: uuid=$UUID" "$D/cass/getsecurityactivity-json.fn?since=$T0&limit=500&$1" |
    python3 -c 'import sys,json
try: d=json.load(sys.stdin)
except Exception: sys.exit(0)
for e in d.get("events",[]): print(e["sev"],e["actor"],e["ip"],e["port"],e["type"],(e.get("user") or "-")+"|"+(e.get("detail") or ""))'
}
settings() { curl -s --max-time 10 -H "Cookie: uuid=$UUID" "$D/cass/getsecuritysettings-json.fn"; }
setab() { curl -s --max-time 10 -H "Cookie: uuid=$UUID" -H "$X" "$D/cass/setsecuritysettings-json.fn?autoblock=$1"; }
code() { curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$@"; }

ORIG_AB=$(settings | python3 -c 'import sys,json; print(str(json.load(sys.stdin).get("autoblock", False)).lower())' 2>/dev/null)
ORIG_AB=${ORIG_AB:-false}
cleanup() {
    setab "$ORIG_AB" > /dev/null
    curl -s -o /dev/null -H "Cookie: uuid=$UUID" -H "$X" "$D/cass/unblockip.fn?ip=$IP_BURST_ON"
    curl -s -o /dev/null -H "Cookie: uuid=$UUID" "$D/cass/deluser.fn?boxuser=${TUSER}"
}
trap cleanup EXIT
setab false > /dev/null

# ─── 18.1 endpoint refuses anonymous ───
test_start "18.1 activity endpoint — anonymous refused"
R=$(curl_noauth "$D/cass/getsecurityactivity-json.fn")
if echo "$R" | grep -q '"events"'; then fail "18.1 anonymous" "returned events: $(echo "$R" | head -c 80)"
else pass "18.1 anonymous gets no events"; fi

# ─── 18.2 non-admin login logged + endpoint refuses non-admin ───
test_start "18.2 non-admin: user_login logged, endpoint refused"
curl_auth "$D/cass/adduser.fn?boxuser=${TUSER}&boxpass=$(urlenc "$TPASS")&useremail=${TUSER}@test.invalid" > /dev/null
TUUID=$(cli login "$TUSER" "$TPASS" 2>/dev/null | grep '"uuid"' | sed 's/.*"uuid": "//;s/".*//')
R=$(curl -s --max-time 10 -H "Cookie: uuid=$TUUID" "$D/cass/getsecurityactivity-json.fn")
EV=$(events "type=user_login")
if [ -z "$TUUID" ]; then fail "18.2 non-admin" "could not create/login $TUSER"
elif echo "$R" | grep -q '"events"'; then fail "18.2 non-admin" "non-admin got events"
elif echo "$EV" | grep -q "^low auth .* user_login ${TUSER}|"; then pass "18.2 user_login (Low, Authenticated) logged; non-admin refused"
else fail "18.2 non-admin" "no user_login row for $TUSER: $(echo "$EV" | head -2)"; fi

# ─── 18.3 admin change logged ───
test_start "18.3 admin change (adduser) logged as Medium / Admin"
EV=$(events "type=user_added")
if echo "$EV" | grep -q "^medium admin .* user_added .*boxuser=${TUSER}"; then pass "18.3 user_added logged"
else fail "18.3 admin change" "no user_added row: $(echo "$EV" | head -2)"; fi

# ─── 18.4 admin login logged ───
test_start "18.4 admin login logged as Low / Admin"
cli login "$USER" "$PASS" > /dev/null 2>&1
EV=$(events "type=admin_login")
if echo "$EV" | grep -q "^low admin "; then pass "18.4 admin_login logged"
else fail "18.4 admin login" "no admin_login row: $(echo "$EV" | head -2)"; fi

# ─── 18.5 unauthenticated GET refused, with the path ───
test_start "18.5 unauthenticated GET refused (path, IP)"
curl -s -o /dev/null -H "CF-Connecting-IP: $IP_ANON" "$D/cass/getusersandemail.fn?p18=$RAND_SUFFIX"
EV=$(events "ip=$IP_ANON&type=get_refused")
if echo "$EV" | grep -q "^medium unauth $IP_ANON 8081 get_refused -|/cass/getusersandemail.fn?p18=$RAND_SUFFIX"; then pass "18.5 get_refused with path + client IP"
else fail "18.5 GET refused" "$(echo "$EV" | head -2)"; fi

# ─── 18.6 unauthenticated POST on 8081 and 8087 ───
test_start "18.6 unauthenticated POST refused on 8081 and 8087"
curl -s -o /dev/null -H "CF-Connecting-IP: $IP_ANON" -X POST --data x=1 "$D/cass/temp18.php"
curl -s -o /dev/null -H "CF-Connecting-IP: $IP_ANON" -X POST --data x=1 "http://localhost:8087/formpost"
EV=$(events "ip=$IP_ANON")
if echo "$EV" | grep -q " 8081 post_refused " && echo "$EV" | grep -q " 8087 upload_refused "; then pass "18.6 post_refused (8081) + upload_refused (8087)"
else fail "18.6 POST refused" "$(echo "$EV" | head -4)"; fi

# ─── 18.6b port + HTTP status filters ───
test_start "18.6b port and HTTP status filters"
EV=$(events "ip=$IP_ANON&port=8087&status=401")
OTHER=$(echo "$EV" | grep -v " 8087 " | grep -c . || true)
if echo "$EV" | grep -q " 8087 upload_refused " && [ "$OTHER" = "0" ] && [ -z "$(events "ip=$IP_ANON&port=8087&status=404")" ]; then
    pass "18.6b port=8087&status=401 returns only that; status=404 on 8087 returns nothing"
else fail "18.6b filters" "$(echo "$EV" | head -3)"; fi

# ─── 18.7 path traversal is Critical ───
test_start "18.7 path traversal logged as Critical"
curl -s -o /dev/null --path-as-is -H "CF-Connecting-IP: $IP_ANON" "$D/cass/../../etc/p18passwd"
EV=$(events "ip=$IP_ANON&sev=critical")
if echo "$EV" | grep -q "^critical unauth $IP_ANON .* path_traversal .*p18passwd"; then pass "18.7 path_traversal (Critical)"
else fail "18.7 traversal" "$(echo "$EV" | head -2)"; fi

# ─── 18.8 failed login (one attempt, well under the 5/5 min limiter) ───
test_start "18.8 failed login logged (Medium, Unauthenticated)"
curl -s -o /dev/null -H "CF-Connecting-IP: $IP_FAIL" "$D/cass/login.fn?boxuser=${TUSER}&boxpass=wrong$RAND_SUFFIX"
EV=$(events "ip=$IP_FAIL&type=login_failed")
if echo "$EV" | grep -q "^medium unauth $IP_FAIL 8081 login_failed ${TUSER}|"; then pass "18.8 login_failed logged"
else fail "18.8 failed login" "$(echo "$EV" | head -2)"; fi

# ─── 18.9 secrets masked in the API and the log file ───
test_start "18.9 session tokens and passwords are masked"
CAN="p18canary${RAND_SUFFIX}"
curl -s -o /dev/null -H "CF-Connecting-IP: $IP_ANON" "$D/cass/getusersandemail.fn?uuid=${CAN}a&boxpass=${CAN}b&q18=mask"
sleep 1
EV=$(events "ip=$IP_ANON&q=q18")
LOGF=$(ls -t "$REPO_ROOT"/scrubber/logs/*_security.log 2>/dev/null | head -1)
if echo "$EV" | grep -q "$CAN"; then fail "18.9 masking" "canary visible through the API"
elif [ -n "$LOGF" ] && grep -q "$CAN" "$LOGF"; then fail "18.9 masking" "canary written to $LOGF"
elif echo "$EV" | grep -q 'uuid=\*\*\*&boxpass=\*\*\*'; then pass "18.9 uuid/boxpass stored as ***"
else fail "18.9 masking" "row not found: $(echo "$EV" | head -2)"; fi

# ─── 18.10 setter needs X-Alt-Request ───
test_start "18.10 settings change without X-Alt-Request refused"
R=$(curl -s --max-time 10 -H "Cookie: uuid=$UUID" "$D/cass/setsecuritysettings-json.fn?autoblock=true")
if echo "$R" | grep -q '"success":false' && settings | grep -q '"autoblock":false'; then pass "18.10 refused, setting unchanged"
else fail "18.10 CSRF guard" "$R"; fi

# ─── 18.11 auto-block OFF: burst logged, nothing blocked ───
test_start "18.11 auto-block off: probe burst logged (High), IP not blocked"
for i in $(seq 1 22); do curl -s -o /dev/null -H "CF-Connecting-IP: $IP_BURST_OFF" "$D/cass/getusersandemail.fn?b=$i"; done
C=$(code -H "CF-Connecting-IP: $IP_BURST_OFF" "$D/cass/getsession.fn")
EV=$(events "ip=$IP_BURST_OFF&type=probe_burst")
if [ "$C" = "200" ] && echo "$EV" | grep -q "^high unauth $IP_BURST_OFF .* probe_burst "; then pass "18.11 burst logged, still reachable"
else fail "18.11 burst off" "HTTP $C; $(echo "$EV" | head -1)"; fi

# ─── 18.12 auto-block ON: blocked on every port ───
test_start "18.12 auto-block on: burst blocks the IP on 8081, 8087, 8086"
setab true > /dev/null
for i in $(seq 1 22); do curl -s -o /dev/null -H "CF-Connecting-IP: $IP_BURST_ON" "$D/cass/getusersandemail.fn?b=$i"; done
C1=$(code -H "CF-Connecting-IP: $IP_BURST_ON" "$D/cass/getsession.fn")
C2=$(code -H "CF-Connecting-IP: $IP_BURST_ON" -X POST "http://localhost:8087/formpost")
C3=$(code -H "CF-Connecting-IP: $IP_BURST_ON" "http://localhost:8086/getaudio.fn?md5=1")
COTHER=$(code -H "CF-Connecting-IP: $IP_ANON" "$D/cass/getsession.fn")
if [ "$C1" = "403" ] && [ "$C2" = "403" ] && [ "$C3" = "403" ] && [ "$COTHER" = "200" ]; then pass "18.12 403 on all ports, other IPs unaffected"
else fail "18.12 auto-block" "8081=$C1 8087=$C2 8086=$C3 other=$COTHER"; fi

# ─── 18.13 block listed, 24 h by default ───
test_start "18.13 block appears in the settings with its duration"
B=$(settings | python3 -c "import sys,json
d=json.load(sys.stdin)
print(next((str(round((b['expires']-b['since'])/60000)) for b in d['blocked'] if b['ip']=='$IP_BURST_ON'), ''))" 2>/dev/null)
MIN=$(settings | python3 -c 'import sys,json; print(json.load(sys.stdin)["blockMinutes"])' 2>/dev/null)
if [ -n "$B" ] && [ "$B" = "$MIN" ]; then pass "18.13 blocked for $B min (setting: $MIN)"
else fail "18.13 block list" "duration '$B' vs setting '$MIN'"; fi

# ─── 18.14 never block loopback ───
test_start "18.14 a loopback burst is never blocked"
for i in $(seq 1 22); do curl -s -o /dev/null "$D/cass/getusersandemail.fn?lb=$i"; done
C=$(code "$D/cass/getsession.fn")
if [ "$C" = "200" ]; then pass "18.14 loopback still served"
else fail "18.14 loopback" "HTTP $C — loopback got blocked"; fi

# ─── 18.15 unblock, logged as admin change ───
test_start "18.15 unblock works and is logged"
R=$(curl -s -H "Cookie: uuid=$UUID" -H "$X" "$D/cass/unblockip.fn?ip=$IP_BURST_ON")
C=$(code -H "CF-Connecting-IP: $IP_BURST_ON" "$D/cass/getsession.fn")
EV=$(events "type=ip_unblocked_by_admin")
if echo "$R" | grep -q '"success":true' && [ "$C" = "200" ] && echo "$EV" | grep -q "^medium admin .*ip=$IP_BURST_ON"; then pass "18.15 unblocked + logged"
else fail "18.15 unblock" "$R; HTTP $C; $(echo "$EV" | head -1)"; fi
setab false > /dev/null

# ─── 18.16 flood: server stays responsive ───
test_start "18.16 1000 anonymous requests: server responsive, events not lost silently"
seq 1 1000 | xargs -P 20 -I{} curl -s -o /dev/null --max-time 10 -H "CF-Connecting-IP: 203.0.113.$((RANDOM % 50 + 200))" "$D/cass/getusersandemail.fn?f={}"
C=$(code --max-time 5 "$D/cass/getsession.fn")
DROPPED=$(settings | python3 -c 'import sys,json; print(json.load(sys.stdin).get("dropped","?"))' 2>/dev/null)
if [ "$C" = "200" ]; then pass "18.16 responsive after flood (events dropped so far: $DROPPED)"
else fail "18.16 flood" "HTTP $C after flood"; fi

print_summary "Phase 18"
