package main

import (
	"log"
	"math/rand/v2"
	"net/http"
	"sync"
	"time"
)

func receiver() http.Handler {
	var mu sync.Mutex
	counts := map[string]int{}
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == "GET" && r.URL.Path == "/health" {
			w.WriteHeader(200)
			return
		}
		if r.Method != "POST" {
			w.WriteHeader(405)
			return
		}
		status := 200
		switch r.URL.Path {
		case "/success":
		case "/slow":
			time.Sleep(3 * time.Second)
		case "/recover":
			id := r.Header.Get("Webhook-Id")
			mu.Lock()
			counts[id]++
			if counts[id] <= 3 {
				status = 503
			} else {
				delete(counts, id)
			}
			mu.Unlock()
		case "/once":
			id := r.Header.Get("Webhook-Id")
			mu.Lock()
			counts[id]++
			if counts[id] == 1 {
				status = 401
			} else {
				delete(counts, id)
			}
			mu.Unlock()
		case "/bench":
			time.Sleep(20 * time.Millisecond)
		case "/failure":
			status = 500
		case "/timeout":
			select {
			case <-time.After(30 * time.Second):
			case <-r.Context().Done():
				return
			}
		case "/rate-limit":
			w.Header().Set("Retry-After", "5")
			status = 429
		case "/unauthorized":
			status = 401
		case "/random":
			if rand.IntN(2) == 0 {
				status = 500
			}
		case "/flaky":
			id := r.Header.Get("Webhook-Id")
			mu.Lock()
			counts[id]++
			if counts[id] < 3 {
				status = 500
			} else {
				delete(counts, id)
			}
			mu.Unlock()
		default:
			status = 404
		}
		w.WriteHeader(status)
	})
}
func main() {
	s := http.Server{Addr: ":8082", Handler: receiver(), ReadHeaderTimeout: 5 * time.Second}
	log.Fatal(s.ListenAndServe())
}
