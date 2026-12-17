package health

import "net/http"

func Live(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	w.Write([]byte(`{"status":"UP","mode":"scaffold"}`))
}
