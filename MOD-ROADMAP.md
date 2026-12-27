# v2rayNG Mod — roadmap

Personal modified build of [v2rayNG](https://github.com/2dust/v2rayNG), based
strictly on version **1.9.39** (tag `1.9.39`, commit
`da347492d3f7de67f54e11592d5c0851eebfe9bc`). Development happens on branch
`1.9.39-mod`; `master` is left as the upstream reference and is not synced
into this branch. Licensed under GPL-3.0, same as upstream (see `LICENSE`).

## Identity

This build installs **alongside** the original app instead of replacing it:

- applicationId: `com.v2ray.ang.mod` (code namespace stays `com.v2ray.ang`)
- Label: **v2rayNG Mod**
- Version name: `1.9.39-mod<N>`

Profiles and settings are therefore separate from the original app's, and
testing a mod build never risks the working install.

## Already in 1.9.39 (no work needed)

Verified in the 1.9.39 source:

- **WireGuard** — Xray core outbound
- **Hysteria 2** — native sidecar plugin (`libhysteria2.so`)
- **XHTTP** and **HTTPUpgrade** transports
- **Reality** security

## Added in Phase 2 (1.9.39-mod2)

- **SSH** (`EConfigType` 11) — Go sidecar `libssh.so`
  (`golang.org/x/crypto/ssh`), password and/or private-key auth,
  loopback SOCKS5 (TCP only), keepalive + reconnect, optional pinned
  host-key fingerprint (otherwise first-seen key is logged, TOFU).
- **AmneziaWG** (12) — Go sidecar `libawg.so` on
  `github.com/amnezia-vpn/amneziawg-go` v0.2.19 userspace netstack
  (no TUN/root), SOCKS5 TCP + UDP, DNS resolved inside the tunnel.
  Supports Jc/Jmin/Jmax, S1–S4, H1–H4 (incl. ranges), I1–I5
  (AmneziaWG 2.0). AmneziaWG 3.0 extras (HeaderProtectionKey,
  RandomTrailers) are not in this core yet.
- **DNSTT** (13) — Go sidecar `libdnstt.so` (dnstt client code,
  CC0, adapted in `mod-plugins/internal/dnsttclient`), resolver modes
  UDP / DoH / DoT with uTLS camouflage for DoH/DoT.
- **Slipstream** (14) — Go sidecar `libslipstream.so` on
  `github.com/aminsaedi/dns-go-core` (Go port of slipstream,
  wire-compatible with the original C implementation), BBR/DCUBIC,
  multiple resolvers. This core cannot enforce certificate pinning
  yet; a profile cert is stored/exported but not verified.

DNSTT and Slipstream servers forward to ONE fixed upstream service, so
each profile also carries the inner backend login (SOCKS5, SSH, or
Shadowsocks AEAD) which the sidecar speaks over tunnel streams.
TCP only for SSH/DNSTT/Slipstream (UDP ASSOCIATE is rejected);
AmneziaWG carries UDP too.

Still to be added: **Hysteria 1**.

## Link formats

Import (clipboard / QR / subscription all share one parser):

- `ssh://user:password@host:port#name`,
  `ssh://user@host:port?privatekey=<base64url(PEM)>&passphrase=..&hostkey=SHA256:..#name`
- `vpn://<base64url(.conf)>` — panel AmneziaWG export (plain conf);
  also AmneziaVPN `vpn://<base64url(qCompress(JSON))>` exports
- `awg://` / `amneziawg://<base64url(.conf)>#name` and query form
  `awg://<privateKey>@host:port?publickey=..&address=..&dns=..&mtu=..&jc=..&s3=..&h1=..&i1=..#name`
- `wg://host:port?private_key=..&public_key=..&jc=..#name` (Throne style)
- `wireguard://...` carrying Amnezia params, or a base64 `.conf`
- raw WireGuard/AmneziaWG `.conf` text, alone or mixed into a
  subscription body (Amnezia params => AmneziaWG profile)
- `dnst://<domain>/<dnstt|slipstream>/<socks|ssh|shadowsocks>?pubkey=..&user=..&password=..#name`
  and `dnst://<base64url(JSON)>` (net2share dnst-url-spec)
- `DNSTT://<pubkey-hex>@<domain>:53?dns=<resolver>#name`,
  `SLIPSTREAM://[user:pass@]<domain>:53?dns=<resolver>[,<resolver>]#name`
  (Slipstreamplus forms)
- `dnstt://<domain>?pubkey=..&dns=..|doh=..|dot=..&inner=socks|ssh|shadowsocks&user=..&password=..`
- `slipstream://<domain>?dns=..&cc=bbr|dcubic&cert=<base64url(DER)>&inner=..&user=..`

Export/share: `ssh://...` as above; AmneziaWG as
`awg://<base64url(.conf)>#name`; DNSTT/Slipstream as the `dnst://`
human form plus extension params `dns=` / `doh=` / `dot=` / `cc=` /
`keepalive=` carrying the resolver choice (the dnst spec leaves the
resolver to the client; unknown params are ignored by other clients).

## Architecture

Each new protocol follows the pattern Hysteria 2 already uses in this
codebase: a native sidecar binary (`lib*.so` in the app's native library
directory, started/stopped by `PluginUtil`/`ProcessService`) exposing a
loopback SOCKS5 port, with the Xray outbound pointing at that port. The app
is excluded from its own VPN, so plugin traffic goes out directly. This
keeps the UI, routing rules, per-app VPN and subscriptions unchanged, and
each protocol can be added and tested one at a time.

Native plugin binaries are built in CI from source kept in this repository;
they are never committed as binaries. New profile types get new
`EConfigType` values (11+) without renumbering existing ones, so stored
profiles stay valid.

Phase 2 added SSH, AmneziaWG, DNSTT and Slipstream together;
Hysteria 1 is next.

## Builds

GitHub Actions (`.github/workflows/build.yml`) builds the APK on pushes to
`1.9.39-mod` and publishes it to the repository **Releases** page. The
release name comes from `versionName` in `V2rayNG/app/build.gradle.kts`:
`1.9.39-mod2` becomes tag `1.9.39-mod2`, title **v2rayNG 1.9.39 Mod2**,
assets like `v2rayNG_1.9.39-Mod2_arm64-v8a.apk`. Bump `versionName` to
`-mod3`, `-mod4`, ... for each new release; pushing again with the same
version refreshes that release's APKs instead of creating a duplicate.
Until the fork owner adds their own `APP_KEYSTORE_*` secrets, CI produces
a **debug-signed** APK: installable, but each run uses a fresh debug key,
so uninstall the previous CI build before installing a newer one.

## Status

- Phase 1 (2026-12-26): package/label rename done (`com.v2ray.ang.mod`,
  **v2rayNG Mod**, version `1.9.39-mod1`), CI workflow committed and GitHub
  Actions enabled in the fork. First green debug-signed APK built.
- Phase 2 (2026-12-26): SSH, AmneziaWG, DNSTT and Slipstream added
  end-to-end (profile types 11–14, add/edit forms, import/export
  links, Go sidecars in `mod-plugins/` built by
  `.github/scripts/build-plugins.sh`), version `1.9.39-mod2`.
  Subscription `vpn://` Amnezia entries now import instead of being
  dropped as an unknown scheme.
- Mod3 (2026-12-26): WireGuard now runs through the same netstack
  sidecar as AmneziaWG (like Nekoray's wgcore), incl. WARP reserved
  bytes; keepalive defaults to 25, MTU clamped to 1280, endpoint
  resolved outside the tunnel, handshake warmup + status logging,
  simple UDP bind (no sendmmsg). Fixed plugin real-ping speaking
  HTTP to SOCKS5-only sidecars (always failed) — now manual SOCKS5
  domain CONNECT + TLS with error classification and WG/AWG retry.
  Fixed `+` in base64 keys being form-decoded to a space at import
  (corrupted WG keys); keys validated as 32 bytes. Sidecar stderr
  drained to app log. Speed: no fixed ping sleeps, sidecar spawned
  before connected broadcast, TUN fd immediate, restart/import
  delays cut. QR/clipboard/subscription all share one parser;
  http:// and socks5:// import added, HTTP share/QR export added,
  oversized QR falls back to copying the link.

- Mod4 (2026-12-26): in-app updater (About → Check for updates).
  Queries only SomeBytee/v2rayNG GitHub Releases, parses 1.9.39-modN
  tags, compares with the running Mod number, picks the device-ABI
  (non-fdroid) APK asset, downloads with progress + size/SHA-256
  verification, then launches the system installer. Signing cert of
  the download is compared with the installed app first: while CI
  builds are debug-signed with a fresh key per run, Android refuses
  install-over, so on mismatch the updater saves a full backup zip
  and the APK to Downloads (both survive uninstall) and guides
  uninstall → install → restore. Once the owner adds APP_KEYSTORE_*
  secrets (stable key), updates install over the top in one tap.
  Source-code/feedback links repointed to SomeBytee/v2rayNG.
  (Mod4 release publish retry after concurrent-run race.)

- Mod5 (2026-12-26): allowInsecure enabled by default everywhere.
  Settings toggle defaults ON (fresh installs) and a one-time
  migration switches it ON for existing installs on first Mod5 run;
  turning it off afterwards sticks. Every newly added config
  (manual form, QR, clipboard, subscription, deep link) gets
  allowInsecure=true when the link does not specify it; an explicit
  `allowInsecure=0` / `insecure=0` in a link is respected, and
  `=1` stays enabled. Existing stored profiles are untouched;
  re-importing a subscription applies the new default. Exported
  share links now carry `allowInsecure=1/0` (Hysteria2 already
  carried `insecure=1/0`). Note: this disables TLS certificate
  verification by default, per owner choice, so self-signed /
  IP-based configs work without manual toggling.

- Mod6 (2026-12-27): instant start/stop, hang fix, mux tuning.
  Hang repro was ping tap-storm + rapid config switching: ping was
  unbounded concurrent native measureDelay, switch was stop-broadcast
  + 120ms sleep + start, stop was fire-and-forget (UI declared
  stopped while core still stopping; receiver unregistered, later
  starts silently no-oped -> force-stop only). Now: serialized
  control thread + generation counter in the daemon, atomic
  switch/restart, bounded stop (3s) with daemon-process-kill
  watchdog backstop, single-flight ping on its own thread, batch
  ping isolated in a :ping process (cancel = kill process),
  disconnect cancels all tests first and always wins, optimistic
  UI, sidecar spawned before core/TUN, immediate foreground
  notification, tun2socks output drained + generation watcher,
  sidecar bounded kill + crash watchdog restart with backoff,
  network-handover underlying-network tracking, secondary VPN DNS,
  DNS queryStrategy UseIPv4 when IPv6 preference is off, daemon
  processes skip WorkManager/routing init. Stage timing logged as
  "mod6: ..." lines.
  Mux (Xray mux.cool, client-only; sources: XTLS Xray docs
  xtls.github.io, sing-box multiplex docs, Nekoray defaults):
  defaults concurrency 8 / xudpConcurrency 16 / QUIC reject,
  values clamped -1..1024 (cleared field can no longer break
  config generation), UI/emission default mismatch fixed,
  guardrails: Vision flow and gRPC/H2 get TCP mux off (XUDP
  kept), XHTTP fully off (own XMUX), non-VMess/VLESS off.
  Per-profile mux override (follow global/on/off) in profile form.
  Mux stays opt-in; it lowers handshake latency for many short
  connections and can hurt bulk downloads.
  CI note: Actions re-enabled by maintainer 2026-12-27 after fork
  usage limit paused workflows; this commit triggers the Mod6 build.


## Mod7 (2026-12-27)
- Connected ping fixed: bottom bar never disabled, immediate
  "Testing..." every tap, ping queued during STARTING instead of
  silent-dropped, 6s lease supersedes wedged native measureDelay,
  sidecar profiles (Hy2/SSH/WG/AWG/DNSTT/Slipstream) ping through
  the live sidecar SOCKS with a 4s bound, generation-tagged UI
  watchdog. Rapid taps coalesce into the in-flight ping.
- Switch oscillation fixed: desired-state mailbox (latest intent
  only) replaces the FIFO restart queue; A->B->A->B coalesces to
  the final tap (<=2 cycles), switch teardown no longer broadcasts
  STOP or stopSelfs the service, stale state broadcasts dropped
  by seq, FAB acts on user intent, disconnect mid-storm wins.
- Easier update/restore: signature-mismatch update now auto-saves
  a verified backup (v2rayNG-ModN-backup.zip, all MMKV stores +
  metadata + custom assets) and the APK to Downloads with correct
  MIME types and actual filenames, one dialog, uninstall blocked
  if backup fails. First launch after reinstall offers one-tap
  Restore (auto-detected when scoped storage allows, else picker
  pre-pointed at Downloads; Android hides a previous install's
  non-media Downloads files on API 33+, so that one file tap is
  unavoidable without broad storage permission). About > Restore
  offers the detected backup first, no permission prompt. Restore
  rehydrates Settings prefs, zip-slip guarded, restarts process.
  True install-over still needs the stable signing key
  (SIGNING-SETUP); then this flow goes dormant automatically.

## Mod8 (2026-12-27)
- Rapid connected ping, Nekoray-mod style: Nekoray's URL test is
  plain HTTP http://cp.cloudflare.com/ with a 3s timeout against
  the live outbound — no TLS handshake per tap. The phone path
  paid fresh SOCKS+TCP+TLS+HTTP to https gstatic every tap
  (Hysteria2 also paid QUIC setup), inflating ms and killing
  tap-tap-tap. Now: dedicated loopback ping inbound routed
  straight to the proxy outbound (routing presets cannot send
  the test direct; native + sidecar profiles unified), two warm
  keep-alive HTTP connections (cp.cloudflare.com +
  www.gstatic.com/generate_204, plain HTTP) pre-warmed on
  connect, kept warm while connected, raced per tap (first
  response wins, loser drained). Every tap is a real fresh
  request; only the handshake is reused. Tap during a ping
  queues one immediate rerun; result flashes in UI. Custom
  delay-test URL in Settings respected as single endpoint.
  Custom-JSON profiles fall back to the old measureDelay path.
  Log: "mod8: ping ms= warm= ep= connectMs= wall=".
- Mux: state logged per connect ("mod8: mux enabled= protocol=
  network= concurrency= xudp= quic=") so active vs skipped+why
  is never silent. Default concurrency 8 -> 32 (8 capped
  parallel streams with head-of-line queueing; old stored 8 is
  treated as 32). Mux benefit is many-connection latency, not
  single ping/download; Vision/gRPC/H2 XUDP-only, XHTTP and
  non-VMess/VLESS skipped, as before.

## Mod9 (2026-12-27)
- Group "Real delay current group configuration" fixed. Root
  cause (Mod6 regression, ours): testAllRealPing sent CANCEL
  before every batch; the :ping process set cancelRequested=true
  and never reset it, so every result was suppressed and nothing
  showed next to configs. Now batches carry an id ("batch|guid"),
  stale results dropped by id, cancel only on disconnect/cancel.
- Best-of-3 per config: each config tested 3 times, lowest
  successful ms shown next to it in the list (-1ms red if all
  fail). Sidecars (Hy2/WG/AWG/SSH/DNSTT/Slipstream) start once
  and all 3 attempts reuse the same instance (warm attempts
  2-3); native profiles measure 3x. Plain-HTTP batch endpoint
  http://cp.cloudflare.com/ like Nekoray/Mod8 unless a custom
  delay-test URL is set. Items show "Testing..." live, results
  land as each config finishes, 6 parallel in isolated :ping
  process so the live connection is untouched. Sorting by test
  results uses the stored best values. Log: "mod9: TYPE
  attempts=[..] best=.. class=..".
- Connected ping tap feel: fade/flash animation removed (instant
  show, alpha pinned 1). Every tap registers same-frame with a
  visible tap count during slow pings and supersedes the
  in-flight measurement instead of queueing behind its timeout;
  superseding taps use fresh parallel plain-HTTP connections
  that do not wait on warm-pool locks. Only latest tap result
  shows; stale threads die at the 3s deadline; disconnect wins.
  Log: "mod9: tap superseding=".

## Mod10 (2026-12-27)
- In-app updater fixed. Root cause of "downloads, then closes
  itself and does nothing": after the download, the signature-
  mismatch prepare stage ran on a background thread with no
  try/catch and called Utils.stopVService, which toasts. Creating
  a Toast on a thread without a Looper throws, uncaught, killing
  the whole app silently. Fixes: Context.toast is now thread-safe
  (always shows on the main thread, never crashes the caller —
  this also fixes the same latent crash in restore); every
  updater stage (check, offer, download, verify, cert, backup,
  installer, uninstall) is guarded and ends in a visible dialog
  with the reason, Retry, and a "Latest release on GitHub"
  fallback; unknown cert result routes through the safe backup
  flow instead of the installer; an already-downloaded verified
  APK in cache is reused instead of re-downloading. Stage log:
  "mod10: updater ...".
- New About row under Check for updates: "Latest release on
  GitHub" opens https://github.com/SomeBytee/v2rayNG/releases/latest
  in the browser (GitHub resolves it to the newest non-draft,
  non-prerelease Mod release). The same link is a button in the
  updater dialogs.
- Connected ping reverted to the Mod8 speed check: warm
  keep-alive pool racing cp.cloudflare.com + gstatic, pre-warmed
  on connect, tap during a ping queues one immediate warm rerun.
  Mod9 superseding taps on fresh cold connections (worse ping
  numbers) removed. Kept from Mod9: fade/flash effect removed
  (instant show), every tap registers instantly with tap count,
  and the group Real-delay best-of-3 fix (separate :ping path,
  no core config change). Log: "mod10: ping tap ...".

## Mod11 (2026-12-27)
- Tiny UI change only, at user request: removed the "(1) (2)"
  tap-count numbers from the connected-ping Testing text. Plain
  "Testing…" as before, result instant with no fade. Mod8 warm
  ping, group Real-delay best-of-3, updater fix and Latest
  release button all unchanged. This build also lets the fixed
  Mod10 updater prove itself via a Mod10 -> Mod11 in-app update.
