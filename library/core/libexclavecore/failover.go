package libexclavecore

// Round 23: fast balancer failover.
//
// The core's observer probes every balancer member once per probeInterval (300 s by default)
// and the strategies (random / leastPing / leastLoad) only look at those probe results. A member
// that stops answering between two probe rounds therefore keeps getting picked, and every new
// connection sent to it fails ("failed to find an available destination > connection refused"),
// for up to the whole interval. With leastPing that is every connection.
//
// This watcher closes that gap without changing the core: every TUN connection carries an error
// tracker (session.TrackedConnectionError) that the outbound handler reports its failure to. When
// the outbound the balancer picked (the access message's Detour) fails while reaching its server,
// that member is marked dead in its observer at once, so the strategy stops picking it for the next
// connection, and it is re-probed soon (2 s, 10 s, 30 s, 60 s, 120 s) the same way the observer
// probes it, coming back as soon as one probe answers. When every member of a balancer looks dead
// (a network change during a probe round, for example) all of them are re-probed right away instead
// of waiting for the next round. Members the watcher marks and recovers are reported to the app's
// status listener like normal probe results.

import (
	"context"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	core "github.com/exclavenetwork/exclave-core/v5"
	"github.com/exclavenetwork/exclave-core/v5/app/observatory"
	v2log "github.com/exclavenetwork/exclave-core/v5/common/log"
	v2net "github.com/exclavenetwork/exclave-core/v5/common/net"
	"github.com/exclavenetwork/exclave-core/v5/transport/internet/tagged"
)

const (
	failoverProbeTimeout   = 5 * time.Second // the core observer's probe timeout
	failoverMarkGap        = time.Second
	failoverAllDeadGap     = 15 * time.Second
	failoverDeadDelay      = 99999999
	failoverMaxReasonBytes = 512
	// a member is marked dead after this many failed connections within failoverFailWindow: one
	// failure can be the destination's (a socks / http member reports an unreachable target the same
	// way), a dead server fails every connection sent to it
	failoverFailCount  = 2
	failoverFailWindow = 10 * time.Second
)

// re-probe delays after a real-traffic failure; after the last one fails the member is left to the
// observer's own rounds until real traffic fails on it again
var failoverRecheckDelays = []time.Duration{
	2 * time.Second, 10 * time.Second, 30 * time.Second, 60 * time.Second, 120 * time.Second,
}

type failoverGroup struct {
	observerTag string
	probeURL    string
	members     []*failoverMember
	lastAllDead time.Time
}

type failoverMember struct {
	tag      string
	group    *failoverGroup
	pending  bool // a re-probe chain is running
	step     int
	lastMark time.Time
	timer    *time.Timer

	windowStart time.Time
	failures    int
}

type balancerFailover struct {
	instance *V2RayInstance
	core     *core.Instance
	ctx      context.Context
	cancel   context.CancelFunc

	mu      sync.Mutex
	members map[string]*failoverMember
}

func newBalancerFailover(instance *V2RayInstance) *balancerFailover {
	ctx, cancel := context.WithCancel(context.Background())
	return &balancerFailover{
		instance: instance,
		core:     instance.core,
		ctx:      ctx,
		cancel:   cancel,
		members:  make(map[string]*failoverMember),
	}
}

// WatchBalancer turns on the fast failover for the members (outbound tags separated by new lines)
// of the balancer observed by observerTag. Call it after Start, once per balancer.
func (instance *V2RayInstance) WatchBalancer(observerTag string, probeURL string, members string) error {
	if instance.closed || !instance.started || instance.core == nil {
		return newError("instance not started")
	}
	if instance.observatory == nil {
		return newError("observatory unavailable")
	}
	if _, err := instance.observatory.GetFeaturesByTag(observerTag); err != nil {
		return err
	}
	if probeURL == "" {
		probeURL = "https://api.v2fly.org/checkConnection.svgz"
	}
	instance.failoverAccess.Lock()
	f := instance.failover
	if f == nil {
		f = newBalancerFailover(instance)
		instance.failover = f
	}
	instance.failoverAccess.Unlock()

	group := &failoverGroup{observerTag: observerTag, probeURL: probeURL}
	f.mu.Lock()
	defer f.mu.Unlock()
	for _, tag := range strings.Split(members, "\n") {
		tag = strings.TrimSpace(tag)
		if tag == "" {
			continue
		}
		if _, found := f.members[tag]; found {
			continue
		}
		m := &failoverMember{tag: tag, group: group}
		group.members = append(group.members, m)
		f.members[tag] = m
	}
	return nil
}

func (instance *V2RayInstance) getFailover() *balancerFailover {
	instance.failoverAccess.Lock()
	defer instance.failoverAccess.Unlock()
	return instance.failover
}

func (instance *V2RayInstance) closeFailover() {
	instance.failoverAccess.Lock()
	f := instance.failover
	instance.failover = nil
	instance.failoverAccess.Unlock()
	if f != nil {
		f.close()
	}
}

func (f *balancerFailover) close() {
	f.cancel()
	f.mu.Lock()
	defer f.mu.Unlock()
	for _, m := range f.members {
		if m.timer != nil {
			m.timer.Stop()
			m.timer = nil
		}
		m.pending = false
	}
}

// failoverReporter is put into the context of every TUN connection; the outbound handler submits
// its error to it (session.SubmitOutboundErrorToOriginator) when it fails to process the connection.
type failoverReporter struct {
	f      *balancerFailover
	access *v2log.AccessMessage
}

func (r *failoverReporter) SubmitError(err error) {
	if err == nil || r.access == nil {
		return
	}
	// the dispatcher sets Detour to the outbound the router / balancer picked before it hands the
	// connection to that outbound, on the goroutine that later reports the outbound's failure
	tag := r.access.Detour
	if tag == "" {
		return
	}
	r.f.reportFailure(tag, err)
}

// isServerFailure tells a failure to reach the proxy server (the member is unusable) from the end of
// a connection that worked (closed by either side, timed out while idle, cancelled).
func isServerFailure(err error) bool {
	message := err.Error()
	// the app or the TUN side gave up while the outbound was still connecting
	for _, s := range []string{"context canceled", "operation was canceled", "closed pipe", "use of closed network connection"} {
		if strings.Contains(message, s) {
			return false
		}
	}
	for _, s := range []string{
		"failed to find an available destination",
		"failed to connect to server",
		"failed to create ssh connection",
		"failed to open ssh proxy connection",
	} {
		if strings.Contains(message, s) {
			return true
		}
	}
	if strings.Contains(message, "connection ends") {
		return false
	}
	for _, s := range []string{
		"connection refused",
		"no route to host",
		"network is unreachable",
		"connection timed out",
	} {
		if strings.Contains(message, s) {
			return true
		}
	}
	return false
}

func (f *balancerFailover) observer(tag string) *observatory.Observer {
	if f.instance.observatory == nil {
		return nil
	}
	feature, err := f.instance.observatory.GetFeaturesByTag(tag)
	if err != nil {
		return nil
	}
	observer, _ := feature.(*observatory.Observer)
	return observer
}

func (f *balancerFailover) currentStatus(observer *observatory.Observer, tag string) *observatory.OutboundStatus {
	report, err := observer.GetObservation(nil)
	if err != nil {
		return nil
	}
	result, ok := report.(*observatory.ObservationResult)
	if !ok {
		return nil
	}
	for _, status := range result.Status {
		if status != nil && status.OutboundTag == tag {
			return status
		}
	}
	return nil
}

func (f *balancerFailover) reportFailure(tag string, err error) {
	if f.ctx.Err() != nil || !isServerFailure(err) {
		return
	}
	f.mu.Lock()
	m := f.members[tag]
	if m == nil {
		f.mu.Unlock()
		return
	}
	now := time.Now()
	if now.Sub(m.windowStart) > failoverFailWindow {
		m.windowStart = now
		m.failures = 0
	}
	m.failures++
	if m.failures < failoverFailCount {
		f.mu.Unlock()
		return
	}
	if now.Sub(m.lastMark) < failoverMarkGap {
		// a burst of connections failing on the same member at once
		f.mu.Unlock()
		return
	}
	m.lastMark = now
	if !m.pending {
		m.pending = true
		m.step = 0
		f.scheduleLocked(m, failoverRecheckDelays[0])
	}
	group := m.group
	f.mu.Unlock()

	observer := f.observer(group.observerTag)
	if observer == nil {
		return
	}
	if status := f.currentStatus(observer, tag); status == nil || status.Alive {
		reason := "real traffic failed: " + err.Error()
		if len(reason) > failoverMaxReasonBytes {
			reason = reason[:failoverMaxReasonBytes]
		}
		f.setStatus(observer, tag, false, 0, reason)
		newError("balancer member [", tag, "] failed to reach its server, not picked until it answers a probe again").Base(err).AtWarning().WriteToLog()
	}
	f.checkAllDead(observer, group)
}

// checkAllDead re-probes every member of a balancer at once when none of them is alive any more.
func (f *balancerFailover) checkAllDead(observer *observatory.Observer, group *failoverGroup) {
	report, err := observer.GetObservation(nil)
	if err != nil {
		return
	}
	result, ok := report.(*observatory.ObservationResult)
	if !ok {
		return
	}
	alive := make(map[string]bool, len(result.Status))
	for _, status := range result.Status {
		if status != nil {
			alive[status.OutboundTag] = status.Alive
		}
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	for _, m := range group.members {
		if isAlive, found := alive[m.tag]; !found || isAlive {
			return
		}
	}
	now := time.Now()
	if now.Sub(group.lastAllDead) < failoverAllDeadGap {
		return
	}
	group.lastAllDead = now
	newError("every member of [", group.observerTag, "] looks dead, probing all of them now").AtWarning().WriteToLog()
	for _, m := range group.members {
		if m.pending {
			continue
		}
		m.pending = true
		m.step = 0
		f.scheduleLocked(m, 0)
	}
}

func (f *balancerFailover) scheduleLocked(m *failoverMember, delay time.Duration) {
	if m.timer != nil {
		m.timer.Stop()
	}
	m.timer = time.AfterFunc(delay, func() { f.recheck(m) })
}

func (f *balancerFailover) recheck(m *failoverMember) {
	if f.ctx.Err() != nil {
		return
	}
	alive, delay, reason := f.probe(m.tag, m.group.probeURL)
	if f.ctx.Err() != nil {
		return
	}
	observer := f.observer(m.group.observerTag)

	f.mu.Lock()
	if alive {
		m.failures = 0
		m.pending = false
		m.step = 0
		m.timer = nil
	} else {
		m.step++
		if m.step < len(failoverRecheckDelays) {
			f.scheduleLocked(m, failoverRecheckDelays[m.step])
		} else {
			m.pending = false
			m.timer = nil
		}
	}
	f.mu.Unlock()

	if observer == nil {
		return
	}
	if alive {
		newError("balancer member [", m.tag, "] answers again (", delay, " ms)").AtInfo().WriteToLog()
	}
	f.setStatus(observer, m.tag, alive, delay, reason)
}

func (f *balancerFailover) setStatus(observer *observatory.Observer, tag string, alive bool, delay int64, reason string) {
	now := time.Now().Unix()
	status := &observatory.OutboundStatus{
		OutboundTag: tag,
		Alive:       alive,
		LastTryTime: now,
	}
	if alive {
		status.Delay = delay
		status.LastSeenTime = now
	} else {
		status.Delay = failoverDeadDelay
		status.LastErrorReason = reason
		if previous := f.currentStatus(observer, tag); previous != nil {
			status.LastSeenTime = previous.LastSeenTime
		}
	}
	observer.UpdateStatus(status)
	if listener := observer.StatusUpdate; listener != nil {
		listener(status)
	}
}

// probe checks one member the way the core's observer does: a GET of the probe URL on a new
// connection through that outbound, 5 s at most, any HTTP response counts as alive.
func (f *balancerFailover) probe(tag string, probeURL string) (bool, int64, string) {
	ctx, cancel := context.WithTimeout(f.ctx, failoverProbeTimeout)
	defer cancel()
	transport := &http.Transport{
		Proxy: func(*http.Request) (*url.URL, error) {
			return nil, nil
		},
		DialContext: func(dialCtx context.Context, network string, addr string) (net.Conn, error) {
			dest, err := v2net.ParseDestination(network + ":" + addr)
			if err != nil {
				return nil, err
			}
			return tagged.Dialer(toContext(dialCtx, f.core), dest, tag)
		},
		TLSHandshakeTimeout: failoverProbeTimeout,
		DisableKeepAlives:   true,
	}
	defer transport.CloseIdleConnections()
	client := &http.Client{
		Transport: transport,
		Timeout:   failoverProbeTimeout,
		CheckRedirect: func(*http.Request, []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, probeURL, nil)
	if err != nil {
		return false, 0, err.Error()
	}
	start := time.Now()
	response, err := client.Do(request)
	if err != nil {
		return false, 0, "probe failed: " + err.Error()
	}
	if response.Body != nil {
		response.Body.Close()
	}
	return true, time.Since(start).Milliseconds(), ""
}
