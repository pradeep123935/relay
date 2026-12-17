FROM golang:1.25-alpine AS build
WORKDIR /src
COPY . .
RUN CGO_ENABLED=0 go build -trimpath -o /app ./cmd/worker
FROM alpine:3.22
COPY --from=build /app /app
USER 65532
EXPOSE 8081
ENTRYPOINT ["/app"]
