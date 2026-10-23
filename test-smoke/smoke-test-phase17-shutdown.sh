#!/bin/bash
#
# SMOKE TEST — Phase 17: shutdown.fn (#3080)
#
# shutdown.fn must stop the server for an admin, answer before it goes, and do nothing for
# anyone else. Before #3080 the handler exited inline, so the admin got an empty reply.
#
# NOT in the master runner: test 17.4 SHUTS THE SERVER DOWN. Run it manually, last, and
# restart DEV afterwards (./run.sh). LOCAL only — refuses REMOTE mode.
#
# Total: 5 tests

source "$(cd "$(dirname "$0")" && pwd)/smoke-common.sh"

printf "\n${BOLD}${CYAN}═══════════════════════════════════════════════════${RESET}\n"
printf "${BOLD}${CYAN}  PHASE 17: shutdown.fn (stops the server!)${RESET}\n"
printf "${BOLD}${CYAN}═══════════════════════════════════════════════════${RESET}\n\n"

# Never shut down a remote server, even with SMOKE_FORCE_PHASE=1.
if $SMOKE_REMOTE; then
    printf "${BOLD}${YELLOW}  PHASE 17: refused in REMOTE mode${RESET} — it shuts the server down\n\n"; exit 0
fi

alive() { [ "$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 "$SERVER/cass/getsession.fn")" = "200" ]; }

RAND_SUFFIX=$(date +%s)$(printf "%04d" $((RANDOM % 10000)))
TUSER="phase17_${RAND_SUFFIX}"
TPASS="P17pass!${RAND_SUFFIX}"

# ─── 17.1 anonymous ───
test_start "17.1 shutdown.fn — anonymous ignored"
RESP=$(curl_noauth --max-time 5 "$SERVER/cass/shutdown.fn" || true)
sleep 2
if alive && ! echo "$RESP" | grep -q shutting_down; then
    pass "17.1 anonymous shutdown.fn ignored (server alive)"
else
    fail "17.1 anonymous shutdown.fn" "server down or answered: $RESP"
fi

# ─── 17.2 non-admin user ───
test_start "17.2 shutdown.fn — non-admin ignored"
ADD=$(curl_auth "$SERVER/cass/adduser.fn?boxuser=${TUSER}&boxpass=$(urlenc "$TPASS")&useremail=${TUSER}@test.invalid")
TUUID=$(cli login "$TUSER" "$TPASS" 2>/dev/null | grep '"uuid"' | sed 's/.*"uuid": "//;s/".*//')
if [ -z "$TUUID" ]; then
    fail "17.2 non-admin shutdown.fn" "could not create/login test user (adduser: $ADD)"
else
    RESP=$(curl -s --max-time 5 -H "Cookie: uuid=$TUUID" "$SERVER/cass/shutdown.fn" || true)
    sleep 2
    if alive && ! echo "$RESP" | grep -q shutting_down; then
        pass "17.2 non-admin shutdown.fn ignored (server alive)"
    else
        fail "17.2 non-admin shutdown.fn" "server down or answered: $RESP"
    fi
fi
alive && curl_auth "$SERVER/cass/deluser.fn?boxuser=${TUSER}" > /dev/null

# ─── 17.3 admin, cross-site (CSRF) ───
test_start "17.3 shutdown.fn — cross-site admin request ignored"
RESP=$(curl_auth --max-time 5 -H "Sec-Fetch-Site: cross-site" "$SERVER/cass/shutdown.fn" || true)
sleep 2
if alive && ! echo "$RESP" | grep -q shutting_down; then
    pass "17.3 cross-site admin shutdown.fn ignored (server alive)"
else
    fail "17.3 cross-site admin shutdown.fn" "server down or answered: $RESP"
fi

# ─── 17.4 admin: answers before exiting ───
test_start "17.4 shutdown.fn — admin gets a response"
if ! alive; then
    fail "17.4 admin shutdown.fn" "server already down before the admin request"
else
    RESP=$(curl_auth --max-time 10 -w '\n%{http_code}' "$SERVER/cass/shutdown.fn" || true)
    CODE=$(echo "$RESP" | tail -1)
    if [ "$CODE" = "200" ] && echo "$RESP" | grep -q '"status":"shutting_down"'; then
        pass "17.4 admin shutdown.fn answered 200 shutting_down"
    else
        fail "17.4 admin shutdown.fn" "expected 200 + shutting_down, got HTTP $CODE: $(echo "$RESP" | head -1)"
    fi
fi

# ─── 17.5 admin: process actually exits ───
test_start "17.5 shutdown.fn — server exits"
GONE=""
for i in $(seq 1 15); do
    if ! port_listening 8081; then GONE=$i; break; fi
    sleep 1
done
if [ -n "$GONE" ]; then
    pass "17.5 server stopped listening ~${GONE}s after shutdown.fn"
else
    fail "17.5 server exits" "port 8081 still listening 15s after admin shutdown.fn"
fi

printf "\n${YELLOW}Server is stopped by this phase — restart DEV with ./run.sh${RESET}\n"
print_summary "Phase 17"
