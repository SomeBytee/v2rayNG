# mod-plugins — native sidecars for v2rayNG Mod

Go sidecar binaries for the protocols Xray does not speak. Each one
reads a JSON config file (path in `argv[1]`, written by `PluginUtil`)
and exposes a loopback SOCKS5 proxy; the app points its Xray outbound
at that port, exactly like the existing `libhysteria2.so` pattern.
Built in CI by `.github/scripts/build-plugins.sh` for arm64-v8a,
armeabi-v7a, x86_64 and x86; never committed as binaries.

| Binary | Protocol | Core |
| --- | --- | --- |
| `libssh.so` | SSH tunnel (direct-tcpip) | `golang.org/x/crypto/ssh` |
| `libawg.so` | AmneziaWG | `github.com/amnezia-vpn/amneziawg-go` netstack |
| `libdnstt.so` | DNSTT DNS tunnel | dnstt client (CC0, adapted in `internal/dnsttclient`) |
| `libslipstream.so` | Slipstream DNS tunnel | `github.com/aminsaedi/dns-go-core` |

DNSTT/Slipstream servers forward to one fixed upstream service, so
those sidecars chain the inner backend protocol (SOCKS5 / SSH /
Shadowsocks AEAD, see `internal/backend`) over tunnel streams.

Local checks:

```sh
go vet ./...
go test ./...
go build ./cmd/libssh ./cmd/libawg ./cmd/libdnstt ./cmd/libslipstream
```
