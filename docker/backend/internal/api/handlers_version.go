package api

import (
	"net/http"

	"github.com/mytoken/server/internal/updatecheck"
)

// handleVersion returns the running build version and the newest stable Docker
// Hub tag. Upstream failures are silent: Latest stays null and updateAvailable
// is false instead of failing the dashboard.
func (s *Server) handleVersion(w http.ResponseWriter, r *http.Request) {
	response := VersionResponse{
		Current: s.version,
		Image:   updatecheck.DefaultImage,
	}
	if s.updateChecker != nil {
		result := s.updateChecker.Check(r.Context())
		response.Current = result.Current
		response.Latest = result.Latest
		response.UpdateAvailable = result.UpdateAvailable
		if result.Image != "" {
			response.Image = result.Image
		}
	}
	w.Header().Set("Cache-Control", "no-store")
	writeJSON(w, http.StatusOK, response)
}
