.PHONY: build test vet run clean

build:
	CGO_ENABLED=0 go build -trimpath -o bin/mytoken-server ./cmd/mytoken-server

test:
	CGO_ENABLED=0 go test ./...

vet:
	go vet ./...

run:
	MYTOKEN_DATA_DIR=$${MYTOKEN_DATA_DIR:-./data} PORT=$${PORT:-8080} go run ./cmd/mytoken-server

clean:
	rm -rf bin
