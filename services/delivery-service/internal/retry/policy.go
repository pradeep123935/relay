package retry

func Retryable(status int) bool { return status == 429 || status >= 500 && status < 600 }
