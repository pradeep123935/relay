package worker

import (
	"context"
	"io"
	"net/http"
	"strings"
	"testing"

	"github.com/pradeep123935/relay/services/delivery-service/internal/database"
	"github.com/pradeep123935/relay/services/delivery-service/internal/signature"
)

type transport func(*http.Request) (*http.Response, error)

func (t transport) RoundTrip(r *http.Request) (*http.Response, error) { return t(r) }

func TestDestinations(t *testing.T) {
	s := NewSender("hooks.example.com", false)
	if !s.permitted("https://hooks.example.com/inbox") {
		t.Fatal("expected trusted host")
	}
	for _, u := range []string{"http://mock-receiver:8082/success", "http://hooks.example.com", "https://hooks.example.com:99", "https://hooks.example.com.evil.test", "https://example.com@hooks.example.com"} {
		if s.permitted(u) {
			t.Fatal(u)
		}
	}
}

func TestSignedRequest(t *testing.T) {
	s := NewSender("", true)
	j := database.Job{URL: "http://mock-receiver:8082/success", EventID: "e1", Body: []byte(`{"data":{"amount":8500}}`), Secret: "test"}
	s.client.Transport = transport(func(r *http.Request) (*http.Response, error) {
		body, _ := io.ReadAll(r.Body)
		stamp := r.Header.Get("Webhook-Timestamp")
		expected := "v1=" + signature.Sign([]byte("test"), []byte("e1."+stamp+"."+string(body)))
		if r.Method != "POST" || string(body) != string(j.Body) || stamp == "" || r.Header.Get("Webhook-Id") != "e1" || r.Header.Get("Webhook-Signature") != expected {
			t.Fatal("incorrect webhook")
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(""))}, nil
	})
	if code, _ := s.post(context.Background(), j); code != 200 {
		t.Fatal(code)
	}
}
