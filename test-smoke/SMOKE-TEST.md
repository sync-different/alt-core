# Smoke Test — alt-core API Regression Suite

Automated regression suite for alt-core's HTTP API. Run after any code change to confirm nothing is broken. 15 phases, 219 tests, ~5 minutes end-to-end on DEV. Runs on macOS and on Windows (Git Bash) — see [Running on Windows](#running-on-windows).

**Location:** all scripts live in `test-smoke/`. The examples below assume you run them from inside that directory. From the repo root, prefix with `test-smoke/` (e.g. `./test-smoke/smoke-test.sh`).

## Quick Start

```bash
# Prerequisites: server running, CLI built (run from repo root)
./run.sh &                 # Start server (if not already running)
./build-cli.sh             # Build CLI (if not already built)

# Enter the smoke-test directory
cd test-smoke

# Run all phases
./smoke-test.sh

# Run a single phase (faster for targeted testing)
./smoke-test-phase6.sh     # Just the upload/download tests
```

## Usage

```bash
# Run all 244 tests across 18 phases
./smoke-test.sh

# Individual phases (counts shown match what each script contains)
./smoke-test-phase1.sh       # Core API endpoints (26 tests)
./smoke-test-phase2.sh       # Security + uiv5 API (25 tests)
./smoke-test-phase3.sh       # Security hardening (15 tests)
./smoke-test-phase4.sh       # Upload security (10 tests)
./smoke-test-phase5.sh       # Fuzz testing (15 tests)
./smoke-test-phase6.sh       # Upload/download functional (14 tests)
./smoke-test-phase7.sh       # Index lifecycle (12 tests)
./smoke-test-phase8.sh       # Upload content & policy (13 tests)
./smoke-test-phase9.sh       # Session & auth lifecycle (14 tests)
./smoke-test-phase10.sh      # HTTP protocol hardening (13 tests)
./smoke-test-phase11.sh      # DoS resistance (7 tests)
./smoke-test-phase12.sh      # Scanner regression corpus (10 tests)
./smoke-test-phase13.sh      # Admin user management CRUD (19 tests)
./smoke-test-phase15.sh      # Admin file types endpoints (18 tests)
./smoke-test-phase16.sh      # File types end to end: scan/index/transcode/stream (10 tests)
./smoke-test-phase18-activity.sh    # Security activity log + auto-block (17 tests)
./smoke-test-phase19-ready-hint.sh  # Folder view ready-to-download hint (4 tests)
./smoke-test-phase14-ffmpeg-rce.sh  # ffmpeg filename command injection (2 tests, ~2 min)

# Flags (work with all scripts)
./smoke-test-phase1.sh --verbose    # Show response body snippets
./smoke-test-phase1.sh --no-color   # Plain output (for CI/logs)

# REMOTE mode — target a non-local server
SMOKE_URL=https://alt.example.com SMOKE_USER=admin SMOKE_PASS='...' ./smoke-test.sh

# Skip the test that locks out the IP for 5 minutes
PHASE9_SKIP_RATELIMIT=1 ./smoke-test.sh

# NOT run by smoke-test.sh — run manually after touching upload/scan/ffmpeg code
./smoke-test-phase14-ffmpeg-rce.sh  # ffmpeg filename command injection (upload → scan → exec, ~50s)
```

**Credentials.** `smoke-common.sh` reads `SMOKE_PASS` from the gitignored `test-smoke/.smoke-creds.local` (a one-line `SMOKE_PASS='...'`) when the env var is unset; env vars always win. Without it the scripts fall back to `admin`/`valid`. On a box whose admin password isn't `valid`, every phase then ABORTs at login, and the failed attempts (~13 for a full run) trip the login rate limiter. Never commit the creds file.

**Phase 9 runs last.** Test 9.14 exercises the login rate limiter, which locks the client out for 5 minutes after 5 failed attempts. Running Phase 9 last means earlier phases get fresh auth. The limiter is in-memory, so **restarting the server clears the lockout** — do that after a full run, or you (and the uiv5 login) will be locked out of DEV. Behind the Cloudflare tunnel the limiter keys on `CF-Connecting-IP` (#3127), so in PROD only the test client is locked out, not every user.

## Phase Inventory

| Phase | Tests | Scope | Runtime |
|------:|------:|-------|---------|
| 1 | 26 | Core API endpoints — auth, search, files, tags, folders, chat, NPE regression | ~5s |
| 2 | 25 | Security gates + uiv5 API — sharing, transcript, folder traversal, UUID probing | ~15s |
| 3 | 15 | Security hardening — shutdown, config, file oracle, info disclosure, Base64 path traversal | ~5s |
| 4 | 10 | Upload security — path traversal, null bytes, empty filenames, dotfiles, chunked metadata | ~3s |
| 5 | 15 | Fuzz / malformed inputs — oversized params, malformed JSON, XSS, null bytes, unicode | ~5s |
| 6 | 14 | Upload/download functional — 3 upload paths, content integrity, chunked download, X-Chunk-MD5 | ~2 min |
| 7 | 12 | Index lifecycle — upload → index → query → delete | ~2 min |
| 8 | 13 | Upload content & policy validation — auth gates, scanner payloads, extension tricks, header injection | ~90s |
| 9 | 14 | Session & authentication lifecycle — UUID entropy, logout invalidation, cookie flags, rate limit | ~60s (+5min IP lockout) |
| 10 | 13 | HTTP protocol & response hardening — CRLF, CORS, smuggling, security headers | ~10s |
| 11 | 7 | DoS resistance — concurrent load, parser DoS, orphan cleanup, unbounded result sets | ~45s |
| 12 | 10 | Scanner regression corpus — replay real-world attack payloads | ~5s |
| 13 | 19 | Admin user management — list/create/delete users, edit email/password, admin gating, session invalidation on password change | ~10s |
| 15 | 18 | Admin file types endpoints — getfiletypes/setfiletypes admin gating, X-Alt-Request CSRF header, 409/400 validation, exact keys (docx ≠ doc), add/remove admin-added types, byte-exact round trip; snapshots + restores FileExtensions config | ~5s |
| 16 | 10 | File types end to end — generated avi/webm/wmv/mxf(10-bit 4:2:2)/braw dropped in a scan root: indexed, grouped as video, transcoded to 4:2:0 HLS, MXF streams; .braw index-only; folder video flags; removed type stops indexing new files. Needs ffmpeg (`$REPO_ROOT/ffmpeg` or PATH) | ~1-2 min |
| 18 | 17 | Security activity log — activity endpoint gating, event logging, filters (port/status), auto-block on probe burst with its never-block rules | ~10s |
| 19 | 4 | Folder view ready-to-download hint — `getfolders-json.fn` lists a new file at once with `ready:false`, flips it to `ready:true` once indexed (same call, no per-file request); at that moment `getfileinfo.fn` and `getfile.fn` both work; folders are never ready | ~40s |
| **Total** | **244** | all phases below and above, including 14 | **~9-15 min** |
| 14 | 2 | ffmpeg filename command-injection RCE (RCE-FINDINGS Finding 3) — 14.1 control transcode reaches the ffmpeg sink; 14.2 uploads a quote-injecting filename and polls ~50s for a `touch <sentinel>` (sentinel = vulnerable). LOCAL instance only | ~1 min |

Phase 11 shows 7 (not 8) because test 11.7 was removed 2026-04-17 after being superseded by 9.14.

## File Structure

| File | Purpose |
|------|---------|
| `smoke-test.sh` | Master runner — sequences phases 1-8, 10, 11, 12, 13, 15, 16, 18, 19, 14, 9 (Phase 9 runs last) |
| `smoke-common.sh` | Shared helpers: auth, env detection (DEV/PROD/REMOTE), WAF awareness, colored output |
| `smoke-test-phase<N>.sh` | One script per phase, runnable standalone |
| `CreateDeleteNotification.java` | Phase 7 helper — writes a `.D_` deletion record into `incoming/` (compiled on first run into `test-files/`, gitignored) |

## Environment Variables

Runtime is configured via env vars — nothing hardcoded beyond sensible defaults.

| Var | Default | Effect |
|-----|---------|--------|
| `SMOKE_URL` | `http://localhost:8081` | Target server. Non-localhost URL enables REMOTE mode |
| `SMOKE_USER` | `admin` | Admin username |
| `SMOKE_PASS` | `valid` (or `.smoke-creds.local`) | Admin password. Sourced from `test-smoke/.smoke-creds.local` when unset (since eec85d3) |
| `SMOKE_NONADMIN_USER` | `user1` | Non-admin user for test 9.12 (role-check) |
| `SMOKE_KNOWN_MD5` | — | Pin a specific file MD5 for test 11.5 instead of discovering via `query.fn` |
| `PHASE9_SKIP_RATELIMIT` | `0` | Skip test 9.14 so running the suite doesn't lock the IP for 5 min |
| `PHASE11_RATELIMIT` | `0` | Enable deprecated 11.7 (superseded by 9.14; left for history) |
| `SMOKE_MIN_SIZE` | `1048576` | Min file size (bytes) for Phase 11.5 test-file discovery |
| `SMOKE_MAX_SIZE` | `524288000` | Max file size for Phase 11.5 — avoids multi-GB files |
| `SMOKE_FORCE_PHASE` | `0` | Force-run phases 4/6/7/8 in REMOTE mode (disabled by default since they need local FS) |

Flags:

| Flag | Effect |
|------|--------|
| `--verbose` | Print extra debug on select tests (JSON response bodies on SKIP, etc.) |
| `--no-color` | Plain output (for CI/logs) |
| `--long` | Phase 11: doubles concurrency and orphan counts for stress testing |

## Running on Windows

The suite runs from **Git Bash** against either a repo server (`run.bat`) or the installed MSI. `smoke-common.sh` handles the platform differences:

| Concern | How it's handled |
|---|---|
| Mode detection | If port 8081 is served by `alt-core.exe`, mode is **PROD** with paths under `%APPDATA%\hivebot\` (`rtserver/incoming`, `scrubber/mobilebackup/upload`, `scrubber/config`). A repo `java.exe` server stays DEV |
| No `lsof` | `port_listening` falls back to `netstat -ano` |
| `python3` | Windows ships a Microsoft Store stub; the harness falls back to `python` / `py -3` and strips the CRLF Python writes to stdout |
| Temp files | Git Bash's `curl`/`java` are native Windows programs that can't open MSYS paths like `/tmp/x` inside `-F "file=@/tmp/x;filename=y"` (curl exit 26 → HTTP 000). `TMPDIR` is set to the mixed form (`C:/Users/.../Temp`) so `mktemp` paths work for both |
| Java classpath | Phase 7 builds it with `;` and native paths |
| Line endings | `.gitattributes` forces `*.sh` to LF (`set -euo pipefail\r` breaks bash) and `*.bat` to CRLF |

Prerequisites:

- Python 3 (`winget install -e --id Python.Python.3.12 --scope user`), then open a new terminal
- CLI jar: `cd alt-core-cli && mvn package` (`build-cli.sh` works from Git Bash too)
- For Phases 6/7 indexing: `%APPDATA%\hivebot\scrubber\mobilebackup\upload` must be a scan folder (Admin → Edit Scan Folders, or `setfolder-json.fn`)
- After Phase 9.14, quit and relaunch alt-core from the tray (or wait 5 minutes) to clear the login lockout

## REMOTE / WAF Mode

When `SMOKE_URL` points to a non-localhost target, the suite enters REMOTE mode:

- **Phases 4, 6, 7, 8 are skipped by default** — they depend on local filesystem checks (incoming folder, direct port 8087 access). Force-run with `SMOKE_FORCE_PHASE=1` if the target is a LAN box you control.
- **Phase 5 becomes WAF-aware** — `check_fuzz_status()` treats HTTP 400/403/406 as pass. If Cloudflare/AWS WAF blocks a malicious payload before it reaches the origin, that's a safe outcome. LOCAL mode still requires HTTP 200.
- **Phase 12 payloads trigger WAF rules too** — those tests use HTTP-level safety checks (404 or no code execution) that work whether or not a WAF intercepted.

## Phase 6: Upload/Download Functional — detail

End-to-end round-trip verification across three upload paths:

| # | Test | What It Verifies |
|---|------|-----------------|
| P6-001 | Full upload HTTP 200 | Netty upload handler accepts file (single-chunk mode) |
| P6-002 | ProcessorService moves file | File arrives at `mobilebackup/upload/` destination |
| P6-003 | Content integrity at destination | Uploaded bytes match exactly |
| P6-004 | 3-chunk upload all HTTP 200 | Chunked upload metadata handled correctly |
| P6-005 | Chunk reassembly + delivery | ProcessorService merges .p files → .b → destination |
| P6-006 | Chunked content integrity | Merged chunks match original concatenated content |
| P6-007 | Full upload getfile.fn download | FileScanner indexes file, getfile.fn serves correct content |
| P6-008 | Chunked getfile.fn download | Reassembled file downloadable with correct content |
| P6-009 | Full upload chunked download | 2-chunk download via `filechunk_size`/`filechunk_offset`, X-Chunk-MD5 verified |
| P6-010 | Chunked upload chunked download | 3-chunk download via `filechunk_size`/`filechunk_offset`, X-Chunk-MD5 verified |
| P6-011 | uiv5-style upload (Netty 8087) | 3 chunks via form field name `upload.<name>.<total>.<idx>.p` |
| P6-012 | uiv5-style Netty reassembly | ProcessorService reassembles .p files, integrity verified |
| P6-013 | uiv5-style upload (8081→Netty) | 3 chunks via multipart POST to port 8081, forwarded to Netty via `connectToNetty()` |
| P6-014 | 8081→Netty reassembly | ProcessorService reassembles .p files, integrity verified |

**Timing:** Phase 6 polls for ProcessorService (~10-20s) and FileScanner (~30-45s). Total runtime: ~2-3 min.

**Three upload paths tested:**
- **Dropzone-style via Netty** (P6-001 to P6-008) — `dzchunkindex`/`dztotalchunkcount` metadata fields with `file` as the form field name. Netty chunked code path
- **uiv5-style direct to Netty** (P6-011/012) — form field name IS the chunk filename (`upload.<name>.<total>.<idx>.p`). Non-chunked path where `getName()` returns the field name — the React frontend's HTTP-mode upload
- **uiv5-style via 8081→Netty** (P6-013/014) — same uiv5 protocol, POSTed to 8081. `processPost()` detects `.p` and forwards to Netty. This is the HTTPS production path when a reverse proxy only exposes 8081

## Phase 7: Index Lifecycle — detail

Upload → verify indexed → delete → verify removed.

| # | Test | What It Verifies |
|---|------|-----------------|
| P7-001 | Full upload — getfile.fn serves content | Uploaded file downloadable with correct content |
| P7-002 | Full upload — getfileinfo.fn returns metadata | `getfileinfo.fn?md5=` returns file metadata from index |
| P7-003 | Full upload — query.fn returns MD5 | File MD5 appears in `query.fn` results |
| P7-004 | Chunked upload — getfile.fn serves content | Reassembled chunked file downloadable |
| P7-005 | Chunked upload — getfileinfo.fn returns metadata | Metadata present in index |
| P7-006 | Chunked upload — query.fn returns MD5 | Chunked file MD5 in search results |
| P7-007 | Full upload deletion — notification created | `.D_` notification placed in `incoming/` |
| P7-008 | Full upload deletion — getfile.fn stops serving | Download no longer serves deleted file |
| P7-009 | Full upload deletion — query.fn no longer returns | Search no longer returns deleted MD5 |
| P7-010 | Chunked upload deletion — notification created | `.D_` notification placed in `incoming/` |
| P7-011 | Chunked upload deletion — getfile.fn stops serving | Download no longer serves deleted file |
| P7-012 | Chunked upload deletion — query.fn no longer returns | Search no longer returns deleted MD5 |

**Requirements:** Uber JAR must be built (`scrubber/target/my-app-1.0-SNAPSHOT.jar`) for compiling the `test-smoke/CreateDeleteNotification.java` helper. The `.D_` record carries the **node** UUID (`scrubber/data/.uuid`), because Super2/paths entries are keyed `<nodeUUID>:<path>/` — a session UUID would never match.

**Timing:** uploads + indexing ~60s, deletion ~10s. Total runtime: ~2-3 min.

## Phase 8–12: Security Hardening (added 2026-04)

Phases 8-12 were added 2026-04-12 through 2026-04-17 in response to a demo-server incident where automated scanners landed 22 exploit payloads over 48 hours. The tests pair with backend fixes landed in the same commits (upload auth gates, HttpOnly/SameSite cookies, X-Content-Type-Options, X-Frame-Options).

- **Phase 8** — Upload auth gates (AUDIT #2/#3), magic-byte / polyglot validation, extension tricks (`photo.jpg.exe`), header injection in filenames, scanner-payload regression
- **Phase 9** — UUID entropy, session invalidation on logout, cookie flags (HttpOnly, SameSite), query-param UUID precedence, concurrent sessions, privilege escalation, stale tokens, login rate limit (5 attempts / 5 min)
- **Phase 10** — CRLF / header injection, CORS origin validation, request smuggling, oversized headers, error-message info disclosure, fingerprinting surface, security response headers
- **Phase 11** — High concurrent requests (connection exhaustion), parser DoS (deep JSON, amplifying inputs), orphan chunk cleanup (disk-fill), result-set DoS. Phase 11.5 exposed a real server concurrency bug and led to nine WebServer performance fixes — see AUDIT.md
- **Phase 12** — Real-world scanner corpus: Next.js prototype-pollution (CVE-2025-29927 variant), VMware vSphere SOAP, Sonatype Nexus JEXL, Log4Shell, Spring4Shell, Struts OGNL, PHP / WordPress / cgi-bin probes. Payloads are inlined as heredocs — when a new payload shows up in logs, add a test here directly

## Verification Status

| Environment | Date | Result | Notes |
|-------------|------|--------|-------|
| DEV (localhost, `feat/folder-ready-hint`) | 2026-11-26 | 244/244 PASS | 18 phases incl. new phase 19 (4/4). Phases 6 and 16 passed on rerun: the first full run hit a 214 s processor stall caused by deleting a 1,000-file test folder, and a missing `alt-core/ffmpeg` |
| PROD (macOS, notarized 2026112601, `main` 84d7437) | 2026-11-26 | 244/244 PASS | 18 phases in 10m 04s, single uninterrupted run, incl. phase 19 4/4 |
| PROD (macOS, notarized 2026112600) | 2026-11-26 | 240/240 PASS | 17 phases in 8m 38s on the stapled, hardened-runtime build |
| DEV (localhost, `main` e7ab01c) | 2026-10-07 | 218/219 → phase 16 fixed, 10/10 ×2 | 15 phases in 5m08s; 16.9 race (scan pass in flight during the save) fixed in e7ab01c |
| PROD (Windows 11, MSI 2026100600) | 2026-10-06 | 191/191 PASS | 13 phases, 5m 51s, after the tray update from 2026093000 (POWER25) |
| DEV (localhost, `main` eec85d3) | 2026-10-06 | 191/191 PASS + phase 14 PASS | 13 phases in 3m 57s; same build passed `test-security/security-gate.sh` (d0 re-runs phases 2/3/9/10 through the tunnel proxy) |
| PROD (Windows 11, MSI 2026093000) | 2026-09-30 | 191/191 PASS | 13 phases; first Windows run (phases 4/6/7/8 rerun after the TMPDIR fix) |
| DEV (localhost) | 2026-04-17 | 168/168 PASS | 12 phases, full suite, REMOTE-mode aware |
| DEV (localhost) | 2026-03-28 | 116/116 PASS | 7 phases, pre-security-expansion baseline |
| PROD (Application Support) | 2026-02-21 | 112/112 PASS | Phase 7 standalone: 12/12 in 1m 03s |

## Exit Codes

| Code | Meaning |
|------|---------|
| `0` | All tests passed |
| `1` | One or more tests failed |

## Requirements

- Server running on `localhost:8081` (or `SMOKE_URL`)
- Upload server on port `8087` (DEV only — skipped in REMOTE mode)
- `alt-core-cli` built (`alt-core-cli/target/alt-core-cli.jar`)
- Admin credentials: `SMOKE_USER`/`SMOKE_PASS`, or `test-smoke/.smoke-creds.local`; falls back to `admin` / `valid`
- `curl`, `java`, `perl`, `python3` in PATH (plus `lsof` on macOS/Linux; Windows uses `netstat`)

## When to Run

- After modifying `WebServer.java` or `HttpUploadServerHandler.java`
- After rebuilding the uber JAR
- Before committing bug fixes
- After merging branches
- When onboarding a new environment (REMOTE mode against a staging target)

## Typical Workflow

```bash
# 1. Make code changes
vim rtserver-maven/src/main/java/javaapplication1/WebServer.java

# 2. Build
./build-rt.sh          # Builds rtserver + uber JAR

# 3. Restart server
lsof -ti:8081 | xargs kill 2>/dev/null
./run.sh &
sleep 5

# 4. Smoke test (all phases)
./smoke-test.sh

# Or just the phase you care about
./smoke-test-phase6.sh
```

## Adding New Tests

Add tests to the appropriate phase script. Phase 12 is the right home for any new scanner/exploit payload observed in logs:

```bash
# Authenticated endpoint
RESP=$(curl_auth "$SERVER/cass/newendpoint.fn?view=json")
if echo "$RESP" | grep -q '"expectedKey"'; then
    pass "newendpoint.fn — description"
else
    fail "newendpoint.fn" "what went wrong"
fi
```

All phase scripts source `smoke-common.sh` which provides:
- `pass()`, `fail()`, `skip()` — result functions
- `curl_auth()`, `curl_noauth()` — authenticated/unauthenticated curl
- `cli()` — alt-core-cli wrapper
- `check_fuzz_status()` — WAF-aware HTTP status check for Phase 5
- `skip_phase_if_remote()` — skip FS-dependent phases in REMOTE mode
- `$UUID`, `$SERVER`, `$SCRIPT_DIR` (scripts dir), `$REPO_ROOT` (repo root) — shared variables
- `print_summary()` — per-phase summary output

## Related Documentation

| File | Description |
|------|-------------|
| `INDEXING_PIPELINE.md` | Upload → index → query → download → delete pipeline reference |
| `internal/SMOKE-TEST-IMPLEMENTED.md` | Full per-test detail, the original 168 tests across 12 phases (Phase 13 added later) |
| `internal/SMOKE-TEST-HISTORY.md` | How the suite grew from 116 → 168 tests, incident-driven timeline |
| `internal/SMOKE-TEST-PLAN.md` | Open coverage gaps (symlinks/TOCTOU, etc.) — candidate Phase 13 |
| `internal/AUDIT.md` | Security audit summary across all phases |
| `internal/AUDIT_ISSUES.md` | Open issues tracker with severity and fix status |
