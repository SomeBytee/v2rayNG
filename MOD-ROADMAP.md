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

## To be added

- **SSH** tunnel
- **Hysteria 1**
- **AmneziaWG** (`.conf` import, Jc/Jmin/Jmax/S1/S2/H1–H4 parameters)
- **DNSTT** (DNS tunnel; server forwards to a fixed SOCKS/SSH service, so the
  profile also carries the inner SOCKS/SSH login; TCP only)
- **Slipstream** (DNS tunnel, same fixed-endpoint chaining as DNSTT)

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

Suggested order: SSH → Hysteria 1 → AmneziaWG → DNSTT → Slipstream.

## Builds

GitHub Actions (`.github/workflows/build.yml`) builds the APK on pushes to
`1.9.39-mod`. Until the fork owner adds their own `APP_KEYSTORE_*` secrets,
CI produces a **debug-signed** APK: installable, but each run uses a fresh
debug key, so uninstall the previous CI build before installing a newer one.

## Status

- Phase 1 (2026-12-26): package/label rename done (`com.v2ray.ang.mod`,
  **v2rayNG Mod**, version `1.9.39-mod1`), CI workflow committed and GitHub
  Actions enabled in the fork. First CI build of the renamed app follows from
  this commit; SSH is the next phase once that build is verified on-device.
