# syntax=docker/dockerfile:1

FROM --platform=$BUILDPLATFORM node:22-alpine AS web-builder
WORKDIR /src/web
RUN npm install -g pnpm@10
COPY web/package.json web/pnpm-workspace.yaml web/pnpm-lock.yaml* ./
RUN pnpm install --no-frozen-lockfile
COPY web/ ./
RUN pnpm run build

FROM --platform=$BUILDPLATFORM golang:1.24-alpine AS go-builder
ARG TARGETOS=linux
ARG TARGETARCH
ARG VERSION=dev
WORKDIR /src/core
COPY core/ ./
COPY --from=web-builder /src/web/dist ./webembed/dist
RUN go mod tidy && \
    CGO_ENABLED=0 GOOS=${TARGETOS} GOARCH=${TARGETARCH} go build -trimpath -ldflags="-s -w -X main.version=${VERSION}" -o /out/cc-ssh ./cmd/cc-ssh

FROM alpine:3.21
RUN apk add --no-cache ca-certificates tzdata && mkdir -p /data
COPY --from=go-builder /out/cc-ssh /usr/local/bin/cc-ssh
VOLUME ["/data"]
EXPOSE 2280
ENV CC_SSH_LISTEN=0.0.0.0:2280 \
    CC_SSH_DATA_DIR=/data
ENTRYPOINT ["/usr/local/bin/cc-ssh", "serve"]
