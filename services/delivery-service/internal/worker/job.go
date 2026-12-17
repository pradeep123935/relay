package worker

import "encoding/json"

type Job struct {
	DeliveryID  string          `json:"deliveryId"`
	EventID     string          `json:"eventId"`
	EndpointURL string          `json:"endpointUrl"`
	Type        string          `json:"type"`
	Data        json.RawMessage `json:"data"`
}
