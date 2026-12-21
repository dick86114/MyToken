package scheduler

import (
	"sync"
	"time"

	"github.com/mytoken/server/internal/model"
)

// Event is broadcast over SSE as
//
//	event: <Type>
//	data: {"type":"<Type>","data":...,"at":<unix>}
type Event struct {
	Type string `json:"type"`
	Data any    `json:"data,omitempty"`
	At   int64  `json:"at"`
	// WorkspaceID identifies the tenant that owns the event. It is stripped
	// from the wire payload (never serialized) and used for SSE filtering.
	WorkspaceID string `json:"-"`
}

// Hub is a fan-out broadcaster with per-subscriber buffering. Slow clients drop
// events instead of blocking the scheduler.
type Hub struct {
	mu          sync.Mutex
	nextID      int
	subscribers map[int]chan Event
}

// NewHub returns an empty event hub.
func NewHub() *Hub {
	return &Hub{subscribers: make(map[int]chan Event)}
}

// Subscribe returns a channel and a cancel function. The channel is closed on
// cancel.
func (h *Hub) Subscribe() (<-chan Event, func()) {
	channel := make(chan Event, 16)
	h.mu.Lock()
	id := h.nextID
	h.nextID++
	h.subscribers[id] = channel
	h.mu.Unlock()

	var once sync.Once
	cancel := func() {
		once.Do(func() {
			h.mu.Lock()
			if existing, ok := h.subscribers[id]; ok {
				delete(h.subscribers, id)
				close(existing)
			}
			h.mu.Unlock()
		})
	}
	return channel, cancel
}

// Publish broadcasts one event without blocking.
func (h *Hub) Publish(event Event) {
	if event.At == 0 {
		event.At = time.Now().Unix()
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	for _, channel := range h.subscribers {
		select {
		case channel <- event:
		default:
		}
	}
}

// PublishSnapshotUpdated emits the snapshot_updated SSE event for a workspace.
func (h *Hub) PublishSnapshotUpdated(workspaceID string, snapshot model.Snapshot) {
	snapshot.Normalize()
	h.Publish(Event{
		Type:        "snapshot_updated",
		WorkspaceID: workspaceID,
		Data: map[string]any{
			"credentialId": snapshot.CredentialID,
			"snapshot":     snapshot,
		},
	})
}

// PublishSyncStatus emits the sync_status SSE event for a workspace.
func (h *Hub) PublishSyncStatus(workspaceID, credentialID, status, reason string) {
	h.Publish(Event{
		Type:        "sync_status",
		WorkspaceID: workspaceID,
		Data: map[string]any{
			"credentialId": credentialID,
			"status":       status,
			"reason":       reason,
		},
	})
}

// PublishAlertFired emits the alert_fired SSE event (Phase 3 engine) for a workspace.
func (h *Hub) PublishAlertFired(workspaceID string, payload any) {
	h.Publish(Event{Type: "alert_fired", WorkspaceID: workspaceID, Data: payload})
}
