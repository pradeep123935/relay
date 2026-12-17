package main

import (
	"net/http/httptest"
	"testing"
)

func TestFlaky(t *testing.T) {
	h := receiver()
	for _, want := range []int{500, 500, 200} {
		r := httptest.NewRequest("POST", "/flaky", nil)
		r.Header.Set("Webhook-Id", "booking-1")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("got %d want %d", w.Code, want)
		}
	}
}
