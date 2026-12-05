package relay

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"log/slog"
	"net/http"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

const (
	maxClientMessageIDLen = 64
	maxHeldPerPane        = 10
	maxTrackedDeliveries  = 200
	deliveryRetention     = 10 * time.Minute
	defaultOfflineHoldTTL = 5 * time.Minute
)

type deliveryPaneKey struct {
	host string
	pane string
}

type deliveryRecord struct {
	id          string
	host        string
	pane        string
	text        string
	expectedSeq uint64

	status      model.MessageDeliveryStatus
	errorCode   string
	errorMsg    string
	createdAt   time.Time
	updatedAt   time.Time
	deliveredAt string
	createdStr  string
	updatedStr  string

	expiryTimer *time.Timer
}

func (r *deliveryRecord) snapshot() model.MessageStatus {
	return model.MessageStatus{
		ID:          r.id,
		Host:        r.host,
		PaneID:      r.pane,
		Status:      r.status,
		ErrorCode:   r.errorCode,
		Error:       r.errorMsg,
		CreatedAt:   r.createdStr,
		UpdatedAt:   r.updatedStr,
		DeliveredAt: r.deliveredAt,
	}
}

// CommandRunner sends a single command to host and returns its CommandResultMsg.
type CommandRunner func(ctx context.Context, hostID string, cmd model.CommandMsg) model.CommandResultMsg

// DeliveryManager tracks asynchronous prompt submissions across the relay ->
// bridge -> agent-session hops (contracts.md §1.7).
//
// Invariants:
//   - At-most-once bridge dispatch: a prompt is written to the host bridge at
//     most once; in-flight disconnects fail rather than re-send.
//   - Idempotent client_message_id: retries return the existing status.
//   - Serialized per-pane ordering: at most one prompt per (host, pane) is in
//     flight to the bridge at a time.
//   - Offline host hold: prompts accepted while the host is temporarily offline
//     stay in "accepted" up to offlineHoldTTL, then dispatch on reconnect using
//     their original expected_seq so bridge safety checks stay intact.
//   - Never logs prompt text.
type DeliveryManager struct {
	state          *State
	runner         CommandRunner
	offlineHoldTTL time.Duration
	now            func() time.Time

	ctx    context.Context
	cancel context.CancelFunc
	wg     sync.WaitGroup

	mu         sync.Mutex
	closed     bool
	byID       map[string]*deliveryRecord
	paneQueues map[deliveryPaneKey][]*deliveryRecord
	inFlight   map[deliveryPaneKey]bool
}

// NewDeliveryManager builds a DeliveryManager backed by state and runner.
func NewDeliveryManager(state *State, runner CommandRunner) *DeliveryManager {
	ctx, cancel := context.WithCancel(context.Background())
	return &DeliveryManager{
		state:          state,
		runner:         runner,
		offlineHoldTTL: defaultOfflineHoldTTL,
		now:            func() time.Time { return time.Now().UTC() },
		ctx:            ctx,
		cancel:         cancel,
		byID:           make(map[string]*deliveryRecord),
		paneQueues:     make(map[deliveryPaneKey][]*deliveryRecord),
		inFlight:       make(map[deliveryPaneKey]bool),
	}
}

// Close cancels background deliveries, stops pending expiry timers, and waits
// for worker goroutines to exit. Safe to call more than once.
func (d *DeliveryManager) Close() {
	d.mu.Lock()
	if d.closed {
		d.mu.Unlock()
		return
	}
	d.closed = true
	for _, rec := range d.byID {
		if rec.expiryTimer != nil {
			rec.expiryTimer.Stop()
			rec.expiryTimer = nil
		}
	}
	d.mu.Unlock()

	d.cancel()
	d.wg.Wait()
}

// SubmitPrompt records an async prompt submission and schedules delivery to the
// target host's bridge. Returns the HTTP status, response payload, or an error
// code/message for immediate rejection (e.g. invalid_request, rate_limited).
func (d *DeliveryManager) SubmitPrompt(
	target commandTarget,
	req model.PromptRequest,
) (int, model.CommandResponse, model.ErrorCode, string) {
	msgID := strings.TrimSpace(req.ClientMessageID)
	if len(msgID) > maxClientMessageIDLen {
		return 0, model.CommandResponse{}, model.ErrInvalidRequest, "client_message_id too long"
	}
	if msgID == "" {
		var buf [8]byte
		if _, err := rand.Read(buf[:]); err != nil {
			return 0, model.CommandResponse{}, model.ErrInternal, "generate message id"
		}
		msgID = hex.EncodeToString(buf[:])
	}

	pk := deliveryPaneKey{host: target.host, pane: target.pane}
	now := d.now()
	nowStr := now.UTC().Format(time.RFC3339)

	var acceptedEvent *model.MessageStatus
	var startWorker bool

	d.mu.Lock()
	if d.closed {
		d.mu.Unlock()
		return 0, model.CommandResponse{}, model.ErrInternal, "relay shutting down"
	}
	d.pruneLocked(now)

	// Idempotent replay check: return existing delivery status without re-dispatching.
	if existing, ok := d.byID[msgID]; ok {
		if existing.host != target.host || existing.pane != target.pane {
			d.mu.Unlock()
			return 0, model.CommandResponse{}, model.ErrInvalidRequest, "client_message_id belongs to another agent"
		}
		switch existing.status {
		case model.MessageStatusAccepted:
			d.mu.Unlock()
			return http.StatusAccepted, model.CommandResponse{
				OK:        true,
				MessageID: existing.id,
				Status:    string(model.MessageStatusAccepted),
			}, "", ""
		case model.MessageStatusDelivered:
			d.mu.Unlock()
			return http.StatusOK, model.CommandResponse{
				OK:        true,
				MessageID: existing.id,
				Status:    string(model.MessageStatusDelivered),
			}, "", ""
		default:
			code := model.ErrorCode(existing.errorCode)
			if code == "" {
				code = model.ErrInternal
			}
			msg := existing.errorMsg
			d.mu.Unlock()
			return 0, model.CommandResponse{}, code, msg
		}
	}

	if len(d.paneQueues[pk]) >= maxHeldPerPane {
		d.mu.Unlock()
		return 0, model.CommandResponse{}, model.ErrRateLimited, "too many pending messages for this agent"
	}

	rec := &deliveryRecord{
		id:          msgID,
		host:        target.host,
		pane:        target.pane,
		text:        req.Text,
		expectedSeq: req.ExpectedSeq,
		status:      model.MessageStatusAccepted,
		createdAt:   now,
		updatedAt:   now,
		createdStr:  nowStr,
		updatedStr:  nowStr,
	}
	rec.expiryTimer = time.AfterFunc(d.offlineHoldTTL, func() {
		d.expireHeld(rec.id)
	})
	d.byID[msgID] = rec
	d.paneQueues[pk] = append(d.paneQueues[pk], rec)
	snap := rec.snapshot()
	acceptedEvent = &snap

	if !d.inFlight[pk] {
		d.inFlight[pk] = true
		startWorker = true
		d.wg.Add(1)
	}
	d.mu.Unlock()

	if acceptedEvent != nil && d.state != nil {
		d.state.UpsertMessageStatus(*acceptedEvent)
	}
	if startWorker {
		go d.drainPane(pk)
	}

	return http.StatusAccepted, model.CommandResponse{
		OK:        true,
		MessageID: msgID,
		Status:    string(model.MessageStatusAccepted),
	}, "", ""
}

// OnHostReady wakes any panes on host that hold accepted messages waiting for
// the host bridge (and its herdr) to become reachable.
func (d *DeliveryManager) OnHostReady(host string) {
	if d.state != nil && (!d.state.HostOnline(host) || !d.state.HerdrOnline(host)) {
		return
	}
	var toStart []deliveryPaneKey
	d.mu.Lock()
	if d.closed {
		d.mu.Unlock()
		return
	}
	for pk, q := range d.paneQueues {
		if pk.host == host && len(q) > 0 && !d.inFlight[pk] {
			d.inFlight[pk] = true
			d.wg.Add(1)
			toStart = append(toStart, pk)
		}
	}
	d.mu.Unlock()

	for _, pk := range toStart {
		go d.drainPane(pk)
	}
}

// FailHost immediately fails every held (queued) message for host (for example,
// when the host is revoked).
func (d *DeliveryManager) FailHost(host string, code model.ErrorCode, msg string) {
	var events []model.MessageStatus
	now := d.now()
	nowStr := now.UTC().Format(time.RFC3339)

	d.mu.Lock()
	for pk, q := range d.paneQueues {
		if pk.host != host {
			continue
		}
		for _, rec := range q {
			if rec.status != model.MessageStatusAccepted {
				continue
			}
			d.failRecordLocked(rec, code, msg, now, nowStr)
			events = append(events, rec.snapshot())
		}
		delete(d.paneQueues, pk)
	}
	d.mu.Unlock()

	for _, ev := range events {
		if d.state != nil {
			d.state.UpsertMessageStatus(ev)
		}
	}
}

func (d *DeliveryManager) expireHeld(msgID string) {
	var ev *model.MessageStatus
	now := d.now()
	nowStr := now.UTC().Format(time.RFC3339)

	d.mu.Lock()
	if d.closed {
		d.mu.Unlock()
		return
	}
	rec, ok := d.byID[msgID]
	if ok && rec.status == model.MessageStatusAccepted {
		pk := deliveryPaneKey{host: rec.host, pane: rec.pane}
		// Only expire records still sitting in the hold queue (not actively in-flight to the bridge).
		q := d.paneQueues[pk]
		idx := -1
		for i, item := range q {
			if item.id == msgID {
				idx = i
				break
			}
		}
		if idx >= 0 {
			d.paneQueues[pk] = append(q[:idx], q[idx+1:]...)
			if len(d.paneQueues[pk]) == 0 {
				delete(d.paneQueues, pk)
			}
			d.failRecordLocked(rec, model.ErrHostOffline, "host did not reconnect in time", now, nowStr)
			snap := rec.snapshot()
			ev = &snap
		}
	}
	d.mu.Unlock()

	if ev != nil && d.state != nil {
		d.state.UpsertMessageStatus(*ev)
	}
}

func (d *DeliveryManager) drainPane(pk deliveryPaneKey) {
	defer d.wg.Done()

	for {
		if d.ctx.Err() != nil {
			d.mu.Lock()
			delete(d.inFlight, pk)
			d.mu.Unlock()
			return
		}
		// Check online status before taking d.mu (lock order: never hold d.mu while calling state).
		hostReady := d.state == nil || (d.state.HostOnline(pk.host) && d.state.HerdrOnline(pk.host))

		var rec *deliveryRecord
		d.mu.Lock()
		q := d.paneQueues[pk]
		if !hostReady || len(q) == 0 || d.closed {
			if len(q) == 0 {
				delete(d.paneQueues, pk)
			}
			delete(d.inFlight, pk)
			d.mu.Unlock()
			return
		}
		rec = q[0]
		d.paneQueues[pk] = q[1:]
		if len(d.paneQueues[pk]) == 0 {
			delete(d.paneQueues, pk)
		}
		// Stop the offline-hold expiry timer once claimed for dispatch: the
		// command budget owns the timeout from here on.
		if rec.expiryTimer != nil {
			rec.expiryTimer.Stop()
			rec.expiryTimer = nil
		}
		d.mu.Unlock()

		now := d.now()
		if now.Sub(rec.createdAt) > d.offlineHoldTTL {
			d.finishFailed(rec, model.ErrHostOffline, "host did not reconnect in time")
			continue
		}

		if d.state != nil {
			agent, exists := d.state.Get(pk.host, pk.pane)
			if !exists {
				d.finishFailed(rec, model.ErrUnknownPane, "unknown pane")
				continue
			}
			if agent.Status == model.StatusBlocked || agent.Prompt != nil {
				d.finishFailed(rec, model.ErrAgentBlocked, "cannot prompt blocked agent; use answer or cancel")
				continue
			}
		}

		res := d.runner(d.ctx, pk.host, model.CommandMsg{
			Action:      "prompt",
			PaneID:      pk.pane,
			ExpectedSeq: rec.expectedSeq,
			Text:        rec.text,
		})
		if d.ctx.Err() != nil {
			return
		}
		if res.OK {
			d.finishDelivered(rec)
		} else {
			code := model.ErrorCode(res.ErrorCode)
			if code == "" {
				code = model.ErrInternal
			}
			d.finishFailed(rec, code, res.Message)
		}
	}
}

func (d *DeliveryManager) finishDelivered(rec *deliveryRecord) {
	now := d.now()
	nowStr := now.UTC().Format(time.RFC3339)

	d.mu.Lock()
	if rec.expiryTimer != nil {
		rec.expiryTimer.Stop()
		rec.expiryTimer = nil
	}
	rec.status = model.MessageStatusDelivered
	rec.errorCode = ""
	rec.errorMsg = ""
	rec.text = "" // Drop prompt text once delivered so memory holds only metadata.
	rec.updatedAt = now
	rec.updatedStr = nowStr
	rec.deliveredAt = nowStr
	snap := rec.snapshot()
	d.mu.Unlock()

	slog.Debug("async prompt delivered", "message_id", rec.id, "host", rec.host, "pane_id", rec.pane)
	if d.state != nil {
		d.state.UpsertMessageStatus(snap)
	}
}

func (d *DeliveryManager) finishFailed(rec *deliveryRecord, code model.ErrorCode, msg string) {
	now := d.now()
	nowStr := now.UTC().Format(time.RFC3339)

	d.mu.Lock()
	d.failRecordLocked(rec, code, msg, now, nowStr)
	snap := rec.snapshot()
	d.mu.Unlock()

	slog.Debug("async prompt failed", "message_id", rec.id, "host", rec.host, "pane_id", rec.pane, "error_code", string(code))
	if d.state != nil {
		d.state.UpsertMessageStatus(snap)
	}
}

func (d *DeliveryManager) failRecordLocked(
	rec *deliveryRecord,
	code model.ErrorCode,
	msg string,
	now time.Time,
	nowStr string,
) {
	if rec.expiryTimer != nil {
		rec.expiryTimer.Stop()
		rec.expiryTimer = nil
	}
	rec.status = model.MessageStatusFailed
	rec.errorCode = string(code)
	rec.errorMsg = msg
	rec.text = "" // Drop prompt text once terminal.
	rec.updatedAt = now
	rec.updatedStr = nowStr
}

func (d *DeliveryManager) pruneLocked(now time.Time) {
	for id, rec := range d.byID {
		if rec.status != model.MessageStatusAccepted && now.Sub(rec.updatedAt) > deliveryRetention {
			delete(d.byID, id)
		}
	}
	if len(d.byID) <= maxTrackedDeliveries {
		return
	}
	type entry struct {
		id string
		at time.Time
	}
	var terminal []entry
	for id, rec := range d.byID {
		if rec.status != model.MessageStatusAccepted {
			terminal = append(terminal, entry{id: id, at: rec.updatedAt})
		}
	}
	sort.Slice(terminal, func(i, j int) bool { return terminal[i].at.Before(terminal[j].at) })
	excess := len(d.byID) - maxTrackedDeliveries
	for i := 0; i < excess && i < len(terminal); i++ {
		delete(d.byID, terminal[i].id)
	}
}
