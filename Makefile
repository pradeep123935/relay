.PHONY: up down demo seed test
up:
	sh scripts/setup.sh
down:
	docker compose down
demo:
	sh scripts/demo.sh
seed:
	sh scripts/seed.sh
test:
	cd services/management-service && mvn test
	cd services/delivery-service && go test ./...
	cd tools/mock-receiver && go test ./...
