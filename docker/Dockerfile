# syntax=docker/dockerfile:1.7
#
# MyToken Docker Edition — single-container build.
# Build context: docker/ (this directory), so run from docker/:
#   docker build -t mytoken .
#   docker buildx build --platform linux/amd64,linux/arm64 -t mytoken .
#
# Stage 1 builds docker/web (React + Vite) and writes its production bundle to
# docker/backend/dist, which is embedded into the Go binary.
FROM node:22-alpine AS web
WORKDIR /src/web
ENV COREPACK_ENABLE_DOWNLOAD_PROMPT=0
ARG PNPM_VERSION=12.25.1
RUN corepack enable && corepack prepare pnpm@${PNPM_VERSION} --activate
COPY web/package.json web/pnpm-lock.yaml web/pnpm-workspace.yaml ./
RUN pnpm install --frozen-lockfile
COPY web/ ./
RUN mkdir -p ../backend/dist && pnpm run build \
    && test -f ../backend/dist/index.html

# Stage 2 builds the static Go binary with the frontend bundle embedded.
FROM golang:1.23-alpine AS backend
WORKDIR /src/backend
ENV CGO_ENABLED=0
COPY backend/go.mod backend/go.sum ./
RUN go mod download
COPY backend/ ./
COPY --from=web /src/backend/dist ./dist
ARG VERSION=dev
ARG TARGETOS=linux
ARG TARGETARCH
RUN export GOOS="${TARGETOS:-linux}"; \
    if [ -n "$TARGETARCH" ]; then export GOARCH="$TARGETARCH"; fi; \
    go build -trimpath -ldflags="-s -w -X main.version=${VERSION}" \
        -o /out/mytoken-server ./cmd/mytoken-server

# Stage 3: distroless, non-root (UID 65532), no shell or package manager.
FROM gcr.io/distroless/static-debian12:nonroot
LABEL org.opencontainers.image.title="MyToken" \
      org.opencontainers.image.description="Self-hosted MyToken usage dashboard, API and cache"
COPY --from=backend /out/mytoken-server /mytoken-server
ENV MYTOKEN_DATA_DIR=/data \
    PORT=8080
EXPOSE 8080
VOLUME ["/data"]
# distroless has no wget/curl; the binary's -healthcheck subcommand probes its
# own /healthz endpoint using the standard library.
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD ["/mytoken-server", "-healthcheck"]
ENTRYPOINT ["/mytoken-server"]
