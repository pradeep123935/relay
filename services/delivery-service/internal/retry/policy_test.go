package retry

import "testing"

func TestRetryable(t *testing.T) {
	for status, want := range map[int]bool{200: false, 401: false, 429: true, 503: true} {
		if Retryable(status) != want {
			t.Errorf("unexpected policy for %d", status)
		}
	}
}
