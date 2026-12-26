// libawg is the AmneziaWG sidecar for v2rayNG Mod. It reads a JSON
// config file (path in argv[1]), brings up a userspace AmneziaWG device
// (amneziawg-go) on a gVisor netstack — no TUN device, no root — and
// exposes a loopback SOCKS5 proxy (TCP CONNECT + UDP ASSOCIATE) whose
// traffic exits through the tunnel.
package main

import (
	"context"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log"
	"net"
	"net/netip"
	"os"
	"strconv"
	"strings"

	"github.com/amnezia-vpn/amneziawg-go/conn"
	"github.com/amnezia-vpn/amneziawg-go/device"
	"github.com/amnezia-vpn/amneziawg-go/tun/netstack"

	"github.com/SomeBytee/v2rayNG/mod-plugins/internal/socks5"
)

type config struct {
	Listen       string   `json:"listen"`
	PrivateKey   string   `json:"privateKey"`
	PublicKey    string   `json:"publicKey"`
	PresharedKey string   `json:"presharedKey,omitempty"`
	Endpoint     string   `json:"endpoint"`
	Addresses    []string `json:"addresses"`
	DNS          []string `json:"dns,omitempty"`
	MTU          int      `json:"mtu,omitempty"`
	AllowedIPs   []string `json:"allowedIps,omitempty"`
	Keepalive    int      `json:"keepalive,omitempty"`
	Jc           *int     `json:"jc,omitempty"`
	Jmin         *int     `json:"jmin,omitempty"`
	Jmax         *int     `json:"jmax,omitempty"`
	S1           *int     `json:"s1,omitempty"`
	S2           *int     `json:"s2,omitempty"`
	S3           *int     `json:"s3,omitempty"`
	S4           *int     `json:"s4,omitempty"`
	H1           string   `json:"h1,omitempty"`
	H2           string   `json:"h2,omitempty"`
	H3           string   `json:"h3,omitempty"`
	H4           string   `json:"h4,omitempty"`
	I1           string   `json:"i1,omitempty"`
	I2           string   `json:"i2,omitempty"`
	I3           string   `json:"i3,omitempty"`
	I4           string   `json:"i4,omitempty"`
	I5           string   `json:"i5,omitempty"`
}

func keyHex(b64 string) (string, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(b64))
	if err != nil {
		// Accept hex keys too.
		if _, herr := hex.DecodeString(strings.TrimSpace(b64)); herr == nil && len(strings.TrimSpace(b64)) == 64 {
			return strings.ToLower(strings.TrimSpace(b64)), nil
		}
		return "", err
	}
	if len(raw) != 32 {
		return "", fmt.Errorf("key length %d, want 32", len(raw))
	}
	return hex.EncodeToString(raw), nil
}

func parseAddrs(list []string) ([]netip.Addr, error) {
	var out []netip.Addr
	for _, item := range list {
		item = strings.TrimSpace(item)
		if item == "" {
			continue
		}
		if strings.Contains(item, "/") {
			prefix, err := netip.ParsePrefix(item)
			if err != nil {
				return nil, err
			}
			out = append(out, prefix.Addr())
			continue
		}
		addr, err := netip.ParseAddr(item)
		if err != nil {
			return nil, err
		}
		out = append(out, addr)
	}
	return out, nil
}

func main() {
	log.SetFlags(log.LstdFlags | log.LUTC)
	if len(os.Args) < 2 {
		log.Fatal("usage: libawg <config.json>")
	}
	data, err := os.ReadFile(os.Args[1])
	if err != nil {
		log.Fatal(err)
	}
	var cfg config
	if err := json.Unmarshal(data, &cfg); err != nil {
		log.Fatal(err)
	}
	if cfg.MTU == 0 {
		cfg.MTU = 1280
	}
	localAddrs, err := parseAddrs(cfg.Addresses)
	if err != nil || len(localAddrs) == 0 {
		log.Fatalf("bad interface addresses %v: %v", cfg.Addresses, err)
	}
	dnsAddrs, err := parseAddrs(cfg.DNS)
	if err != nil {
		log.Fatalf("bad DNS addresses %v: %v", cfg.DNS, err)
	}
	if len(dnsAddrs) == 0 {
		dnsAddrs = []netip.Addr{netip.MustParseAddr("1.1.1.1")}
	}

	tunDev, tnet, err := netstack.CreateNetTUN(localAddrs, dnsAddrs, cfg.MTU)
	if err != nil {
		log.Fatal(err)
	}
	dev := device.NewDevice(tunDev, conn.NewDefaultBind(),
		device.NewLogger(device.LogLevelError, "awg: "))

	privHex, err := keyHex(cfg.PrivateKey)
	if err != nil {
		log.Fatalf("private key: %v", err)
	}
	pubHex, err := keyHex(cfg.PublicKey)
	if err != nil {
		log.Fatalf("public key: %v", err)
	}
	var ipc strings.Builder
	fmt.Fprintf(&ipc, "private_key=%s\n", privHex)
	writeInt := func(name string, v *int) {
		if v != nil {
			fmt.Fprintf(&ipc, "%s=%d\n", name, *v)
		}
	}
	writeInt("jc", cfg.Jc)
	writeInt("jmin", cfg.Jmin)
	writeInt("jmax", cfg.Jmax)
	writeInt("s1", cfg.S1)
	writeInt("s2", cfg.S2)
	writeInt("s3", cfg.S3)
	writeInt("s4", cfg.S4)
	writeStr := func(name, v string) {
		if strings.TrimSpace(v) != "" {
			fmt.Fprintf(&ipc, "%s=%s\n", name, strings.TrimSpace(v))
		}
	}
	writeStr("h1", cfg.H1)
	writeStr("h2", cfg.H2)
	writeStr("h3", cfg.H3)
	writeStr("h4", cfg.H4)
	writeStr("i1", cfg.I1)
	writeStr("i2", cfg.I2)
	writeStr("i3", cfg.I3)
	writeStr("i4", cfg.I4)
	writeStr("i5", cfg.I5)
	ipc.WriteString("replace_peers=true\n")
	fmt.Fprintf(&ipc, "public_key=%s\n", pubHex)
	if cfg.PresharedKey != "" {
		pskHex, err := keyHex(cfg.PresharedKey)
		if err != nil {
			log.Fatalf("preshared key: %v", err)
		}
		fmt.Fprintf(&ipc, "preshared_key=%s\n", pskHex)
	}
	fmt.Fprintf(&ipc, "endpoint=%s\n", cfg.Endpoint)
	allowed := cfg.AllowedIPs
	if len(allowed) == 0 {
		allowed = []string{"0.0.0.0/0", "::/0"}
	}
	ipc.WriteString("replace_allowed_ips=true\n")
	for _, cidr := range allowed {
		cidr = strings.TrimSpace(cidr)
		if cidr == "" {
			continue
		}
		if !strings.Contains(cidr, "/") {
			if strings.Contains(cidr, ":") {
				cidr += "/128"
			} else {
				cidr += "/32"
			}
		}
		fmt.Fprintf(&ipc, "allowed_ip=%s\n", cidr)
	}
	if cfg.Keepalive > 0 {
		fmt.Fprintf(&ipc, "persistent_keepalive_interval=%d\n", cfg.Keepalive)
	}
	if err := dev.IpcSet(ipc.String()); err != nil {
		log.Fatalf("configuring AmneziaWG device: %v", err)
	}
	if err := dev.Up(); err != nil {
		log.Fatalf("bringing AmneziaWG device up: %v", err)
	}
	log.Printf("awg: device up, endpoint %s", cfg.Endpoint)

	resolve := func(dest string) (netip.AddrPort, error) {
		host, portStr, err := net.SplitHostPort(dest)
		if err != nil {
			return netip.AddrPort{}, err
		}
		port, err := strconv.Atoi(portStr)
		if err != nil {
			return netip.AddrPort{}, err
		}
		if ip, err := netip.ParseAddr(host); err == nil {
			return netip.AddrPortFrom(ip, uint16(port)), nil
		}
		// Resolve inside the tunnel so DNS does not leak.
		addrs, err := tnet.LookupHost(host)
		if err != nil || len(addrs) == 0 {
			return netip.AddrPort{}, fmt.Errorf("resolving %s in tunnel: %v", host, err)
		}
		ip, err := netip.ParseAddr(addrs[0])
		if err != nil {
			return netip.AddrPort{}, err
		}
		return netip.AddrPortFrom(ip, uint16(port)), nil
	}

	srv := &socks5.Server{
		Dial: func(ctx context.Context, dest string) (net.Conn, error) {
			addrPort, err := resolve(dest)
			if err != nil {
				return nil, err
			}
			return tnet.DialContextTCPAddrPort(ctx, addrPort)
		},
		DialUDP: func(ctx context.Context, dest string) (net.PacketConn, error) {
			addrPort, err := resolve(dest)
			if err != nil {
				return nil, err
			}
			udpConn, err := tnet.DialUDPAddrPort(netip.AddrPort{}, addrPort)
			if err != nil {
				return nil, err
			}
			return &connectedPacketConn{Conn: udpConn, remote: addrPort}, nil
		},
	}
	if err := socks5.ListenAndServe(cfg.Listen, srv); err != nil {
		log.Fatal(fmt.Errorf("awg sidecar: %w", err))
	}
}

// connectedPacketConn adapts a connected gonet UDP conn to PacketConn.
type connectedPacketConn struct {
	net.Conn
	remote netip.AddrPort
}

func (c *connectedPacketConn) ReadFrom(p []byte) (int, net.Addr, error) {
	n, err := c.Conn.Read(p)
	return n, net.UDPAddrFromAddrPort(c.remote), err
}

func (c *connectedPacketConn) WriteTo(p []byte, _ net.Addr) (int, error) {
	return c.Conn.Write(p)
}
