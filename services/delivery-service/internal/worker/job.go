package worker

import (
	"bytes"
	"context"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/pradeep123935/relay/services/delivery-service/internal/database"
	"github.com/pradeep123935/relay/services/delivery-service/internal/signature"
)

var _, carrierNetwork, _ = net.ParseCIDR("100.64.0.0/10")

type Sender struct {
	client  *http.Client
	allowed map[string]bool
	mock    bool
}

// Only explicitly trusted destinations. No redirects or environment proxies.
func NewSender(hosts string, mock bool) *Sender {
	allowed := map[string]bool{}
	for _, name := range strings.Split(hosts, ",") {
		if name = strings.TrimSpace(name); name != "" {
			allowed[strings.ToLower(name)] = true
		}
	}
	transport := &http.Transport{MaxIdleConnsPerHost: 8, IdleConnTimeout: 30 * time.Second,
		DialContext: func(ctx context.Context, network, address string) (net.Conn, error) {
			d := net.Dialer{Timeout: 3 * time.Second}
			if mock && address == "mock-receiver:8082" {
				return d.DialContext(ctx, network, address)
			}
			host, port, err := net.SplitHostPort(address)
			if err != nil {
				return nil, err
			}
			ips, err := net.DefaultResolver.LookupIPAddr(ctx, host)
			if err != nil {
				return nil, err
			}
			for _, entry := range ips {
				ip := entry.IP
				if ip.IsGlobalUnicast() && !ip.IsPrivate() && !carrierNetwork.Contains(ip) {
					return d.DialContext(ctx, network, net.JoinHostPort(ip.String(), port))
				}
			}
			return nil, &net.AddrError{Err: "no permitted address", Addr: address}
		}}
	return &Sender{client: &http.Client{Transport: transport, Timeout: 5 * time.Second,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}, allowed: allowed, mock: mock}
}

func (s *Sender) permitted(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil || u.User != nil || u.Fragment != "" {
		return false
	}
	if u.Scheme == "http" {
		return s.mock && u.Host == "mock-receiver:8082"
	}
	return u.Scheme == "https" && (u.Port() == "" || u.Port() == "443") && s.allowed[strings.ToLower(u.Hostname())]
}

func (s *Sender) post(ctx context.Context, j database.Job) (int, int) {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, j.URL, bytes.NewReader(j.Body))
	if err != nil {
		return 0, 0
	}
	stamp := strconv.FormatInt(time.Now().Unix(), 10)
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Webhook-Id", j.EventID)
	req.Header.Set("Webhook-Timestamp", stamp)
	signed := append([]byte(j.EventID+"."+stamp+"."), j.Body...)
	req.Header.Set("Webhook-Signature", "v1="+signature.Sign([]byte(j.Secret), signed))
	resp, err := s.client.Do(req)
	if err != nil {
		return 0, 0
	}
	defer resp.Body.Close()
	io.Copy(io.Discard, io.LimitReader(resp.Body, 8192))
	after, _ := strconv.Atoi(resp.Header.Get("Retry-After"))
	return resp.StatusCode, min(300, max(0, after))
}
