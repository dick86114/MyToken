// Package assets exposes the embedded frontend bundle.
package assets

import "embed"

// DistFS contains the Vite production build. docker/web builds into
// docker/backend/dist; the checked-in index.html is only a placeholder so that
// `go build` works before the frontend bundle exists.
//
//go:embed all:dist
var DistFS embed.FS
