package libexclavecore

// Balancer failover (Round 23, reworked in Round 25).
//
// The core's observer probes every balancer member once per probeInterval (300 s by default) and the
// strategies (random / leastPing / leastLoad) only look at those probe results. A member that stops
// answering between two rounds keeps being picked until the next round.
//
// This watcher closes that gap without changing the core, and without ever deciding from real-traffic
// errors alone that a member is dead:
//
//   - A failure to reach a member's server is only a hint. It comes from a TUN connection (its context
//     carries an error tracker the outbound reports to, with the member that was picked), or from the
//     core log (for connections the core makes itself, such as remote DNS queries, which carry no
//     tracker and name no member). A hint starts an active probe through the member (or through every
//     member of the balancer when the member is not known): the same GET of the probe URL on a new
//     connection that the observer does, 5 s at most.
//   - Only a failed probe marks a member dead, and only when another member of the balancer answered
//     (or is still alive). When no member answers, it is the device's network (or every server at
//     once), not one member: the statuses are left as they are, so the strategy keeps spreading
//     connections instead of piling everything onto the core's fallback (the first member), and all
//     members are probed again every 15 s for two minutes.
//   - A member marked dead is probed again after 10 s, 30 s, 60 s and 120 s and comes back with the
//     first answer; after that the observer's own rounds take over.
//   - When the device's network changes, the app calls BalancerNetworkChanged: every member is probed
//     again a few seconds later.
//
// Members the watcher marks and recovers are reported to the app's status listener like normal probe
// results.

import (
	"context"
	"fmt"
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
	failoverDeadDelay      = 99999999
	failoverMaxReasonBytes = 512

	// a member is probed at most this often because of failure hints
	failoverMemberProbeGap = 5 * time.Second
	// a whole balancer is probed at most this often because of failure hints
	failoverGroupRoundGap = 10 * time.Second
	// log lines written while (or just after) our own probes run are their own failures
	failoverQuietAfterProbe = 2 * time.Second
	// when no member answers, every member is probed again this often, this many times
	failoverAllDeadRetryGap   = 15 * time.Second
	failoverAllDeadRetryCount = 8
	// probe round after a network change, once the new network had a moment to settle
	failoverNetworkChangeDelay = 3 * time.Second
)

// re-probe delays of a member marked dead; after the last one the observer's own rounds take over
var failoverRecheckDelays = []time.Duration{
	10 * time.Second, 30 * time.Second, 60 * time.Second, 120 * time.Second,
}

type failoverGroup struct {
	observerTag string
	probeURL    string
	members     []*failoverMember

	roundRunning   bool
	lastRound      time.Time
	allDeadRetries int
	retryTimer     *time.Timer
}

type failoverMember struct {
	tag   string
	group *failoverGroup

	probing   bool
	lastProbe time.Time

	// re-probe chain of a member marked dead
	recheckStep  int
	recheckTimer *time.Timer
}

type balancerFailover struct {
	instance *V2RayInstance
	core     *core.Instance
	ctx      context.Context
	cancel   context.CancelFunc

	mu           sync.Mutex
	groups       []*failoverGroup
	members      map[string]*failoverMember
	activeProbes int
	quietUntil   time.Time
	networkTimer *time.Timer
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

// WatchBalancer turns on the failover for the members (outbound tags separated by new lines) of the
// balancer observed by observerTag. Call it after Start, once per balancer.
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
	if len(group.members) > 0 {
		f.groups = append(f.groups, group)
	}
	return nil
}

// BalancerNetworkChanged tells the failover that the device's network changed: every balancer member
// is probed again a few seconds later (results from the old network say nothing about the new one).
func (instance *V2RayInstance) BalancerNetworkChanged() {
	f := instance.getFailover()
	if f == nil {
		return
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.ctx.Err() != nil {
		return
	}
	if f.networkTimer != nil {
		f.networkTimer.Stop()
	}
	f.networkTimer = time.AfterFunc(failoverNetworkChangeDelay, func() {
		f.mu.Lock()
		groups := append([]*failoverGroup(nil), f.groups...)
		for _, g := range groups {
			g.allDeadRetries = 0
		}
		f.mu.Unlock()
		for _, g := range groups {
			f.startRound(g, true, "network changed")
		}
	})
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
	if f.networkTimer != nil {
		f.networkTimer.Stop()
		f.networkTimer = nil
	}
	for _, g := range f.groups {
		if g.retryTimer != nil {
			g.retryTimer.Stop()
			g.retryTimer = nil
		}
	}
	for _, m := range f.members {
		if m.recheckTimer != nil {
			m.recheckTimer.Stop()
			m.recheckTimer = nil
		}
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
	r.f.hintMember(tag, err.Error())
}

// isServerFailure tells a failure to reach the proxy server from the end of a connection that worked
// (closed by either side, timed out while idle) or one the app / TUN side gave up on.
func isServerFailure(message string) bool {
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

// onLogMessage sees every core log message: an outbound failing to reach its server is a hint for
// every balancer (the log line does not say which member it was).
func (f *balancerFailover) onLogMessage(msg *v2log.GeneralMessage) {
	if msg.Severity > v2log.Severity_Warning || f.ctx.Err() != nil {
		return
	}
	message := fmt.Sprint(msg.Content)
	if !strings.Contains(message, "failed to process outbound traffic") || !isServerFailure(message) ||
		strings.Contains(message, "balancer member [") || strings.Contains(message, "no member of [") {
		return
	}
	f.mu.Lock()
	if f.activeProbes > 0 || time.Now().Before(f.quietUntil) {
		// our own probes through a dead member fail the same way
		f.mu.Unlock()
		return
	}
	groups := append([]*failoverGroup(nil), f.groups...)
	f.mu.Unlock()
	for _, g := range groups {
		f.startRound(g, false, "outbound failed to reach its server")
	}
}

// hintMember: a connection sent to this member failed to reach its server; probe it.
func (f *balancerFailover) hintMember(tag string, message string) {
	if f.ctx.Err() != nil || !isServerFailure(message) {
		return
	}
	f.mu.Lock()
	m := f.members[tag]
	if m == nil || m.probing || m.group.roundRunning || time.Since(m.lastProbe) < failoverMemberProbeGap {
		f.mu.Unlock()
		return
	}
	m.probing = true
	m.lastProbe = time.Now()
	f.mu.Unlock()
	go f.probeMemberAfterFailure(m, message)
}

func (f *balancerFailover) probeMemberAfterFailure(m *failoverMember, message string) {
	alive, delay, reason := f.probe(m.tag, m.group.probeURL)
	f.mu.Lock()
	m.probing = false
	f.mu.Unlock()
	if f.ctx.Err() != nil {
		return
	}
	observer := f.observer(m.group.observerTag)
	if observer == nil {
		return
	}
	if alive {
		// the server answers: the failure was the destination's, the app's or a moment's
		if status := f.currentStatus(observer, m.tag); status != nil && !status.Alive {
			f.setStatus(observer, m.tag, true, delay, "")
		}
		return
	}
	if !f.anotherMemberAlive(observer, m) {
		// marking it would leave no member: find out whether any member answers at all
		f.startRound(m.group, true, "the last alive member failed")
		return
	}
	f.markDead(observer, m, "real traffic failed ("+message+"), then "+reason)
}

func (f *balancerFailover) anotherMemberAlive(observer *observatory.Observer, m *failoverMember) bool {
	alive := f.aliveMap(observer)
	for _, other := range m.group.members {
		if other == m {
			continue
		}
		if isAlive, found := alive[other.tag]; !found || isAlive {
			// a member without a result counts as alive, as in the strategies
			return true
		}
	}
	return false
}

func (f *balancerFailover) markDead(observer *observatory.Observer, m *failoverMember, reason string) {
	if len(reason) > failoverMaxReasonBytes {
		reason = reason[:failoverMaxReasonBytes]
	}
	wasAlive := true
	if status := f.currentStatus(observer, m.tag); status != nil {
		wasAlive = status.Alive
	}
	f.setStatus(observer, m.tag, false, 0, reason)
	f.mu.Lock()
	if m.recheckTimer == nil {
		m.recheckStep = 0
		f.scheduleRecheckLocked(m)
	}
	f.mu.Unlock()
	if wasAlive {
		newError("balancer member [", m.tag, "] does not answer its probe, not picked until it answers again: ", reason).AtWarning().WriteToLog()
	}
}

func (f *balancerFailover) scheduleRecheckLocked(m *failoverMember) {
	if m.recheckStep >= len(failoverRecheckDelays) {
		m.recheckTimer = nil
		return
	}
	m.recheckTimer = time.AfterFunc(failoverRecheckDelays[m.recheckStep], func() { f.recheck(m) })
}

func (f *balancerFailover) recheck(m *failoverMember) {
	if f.ctx.Err() != nil {
		return
	}
	observer := f.observer(m.group.observerTag)
	if observer == nil {
		return
	}
	if status := f.currentStatus(observer, m.tag); status != nil && status.Alive {
		// a probe round already brought it back
		f.mu.Lock()
		m.recheckTimer = nil
		f.mu.Unlock()
		return
	}
	alive, delay, reason := f.probe(m.tag, m.group.probeURL)
	if f.ctx.Err() != nil {
		return
	}
	f.mu.Lock()
	if alive {
		m.recheckTimer = nil
	} else {
		m.recheckStep++
		f.scheduleRecheckLocked(m)
	}
	f.mu.Unlock()
	if alive {
		newError("balancer member [", m.tag, "] answers again (", delay, " ms)").AtInfo().WriteToLog()
		f.setStatus(observer, m.tag, true, delay, "")
	} else if status := f.currentStatus(observer, m.tag); status != nil && !status.Alive {
		f.setStatus(observer, m.tag, false, 0, reason)
	}
}

// startRound probes every member of the balancer at once; force skips the rate limit.
func (f *balancerFailover) startRound(g *failoverGroup, force bool, why string) {
	f.mu.Lock()
	if f.ctx.Err() != nil || g.roundRunning || (!force && time.Since(g.lastRound) < failoverGroupRoundGap) {
		f.mu.Unlock()
		return
	}
	g.roundRunning = true
	g.lastRound = time.Now()
	f.mu.Unlock()
	go f.round(g, why)
}

type failoverProbeResult struct {
	alive  bool
	delay  int64
	reason string
}

func (f *balancerFailover) round(g *failoverGroup, why string) {
	results := make([]failoverProbeResult, len(g.members))
	var wg sync.WaitGroup
	for i, m := range g.members {
		wg.Add(1)
		go func(i int, m *failoverMember) {
			defer wg.Done()
			alive, delay, reason := f.probe(m.tag, g.probeURL)
			results[i] = failoverProbeResult{alive, delay, reason}
		}(i, m)
	}
	wg.Wait()

	f.mu.Lock()
	g.roundRunning = false
	f.mu.Unlock()
	if f.ctx.Err() != nil {
		return
	}
	observer := f.observer(g.observerTag)
	if observer == nil {
		return
	}

	anyAlive := false
	for _, r := range results {
		if r.alive {
			anyAlive = true
			break
		}
	}
	if !anyAlive {
		// no member answers: the device's network (or every server at once). Leave the statuses, so
		// the strategy keeps choosing as before instead of sending everything to the core's fallback
		// (the first member), and ask again soon.
		f.mu.Lock()
		retry := g.allDeadRetries < failoverAllDeadRetryCount
		if retry {
			g.allDeadRetries++
			if g.retryTimer != nil {
				g.retryTimer.Stop()
			}
			g.retryTimer = time.AfterFunc(failoverAllDeadRetryGap, func() {
				f.startRound(g, true, "no member answered")
			})
		}
		f.mu.Unlock()
		newError("no member of [", g.observerTag, "] answered its probe (", why, "): looks like the network, not the members; statuses kept").AtWarning().WriteToLog()
		return
	}

	f.mu.Lock()
	g.allDeadRetries = 0
	if g.retryTimer != nil {
		g.retryTimer.Stop()
		g.retryTimer = nil
	}
	f.mu.Unlock()
	for i, m := range g.members {
		r := results[i]
		if r.alive {
			f.setStatus(observer, m.tag, true, r.delay, "")
		} else {
			f.markDead(observer, m, r.reason+" ("+why+")")
		}
	}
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

func (f *balancerFailover) statuses(observer *observatory.Observer) []*observatory.OutboundStatus {
	report, err := observer.GetObservation(nil)
	if err != nil {
		return nil
	}
	result, ok := report.(*observatory.ObservationResult)
	if !ok {
		return nil
	}
	return result.Status
}

func (f *balancerFailover) aliveMap(observer *observatory.Observer) map[string]bool {
	alive := make(map[string]bool)
	for _, status := range f.statuses(observer) {
		if status != nil {
			alive[status.OutboundTag] = status.Alive
		}
	}
	return alive
}

func (f *balancerFailover) currentStatus(observer *observatory.Observer, tag string) *observatory.OutboundStatus {
	for _, status := range f.statuses(observer) {
		if status != nil && status.OutboundTag == tag {
			return status
		}
	}
	return nil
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
	f.mu.Lock()
	f.activeProbes++
	f.mu.Unlock()
	defer func() {
		f.mu.Lock()
		f.activeProbes--
		if quiet := time.Now().Add(failoverQuietAfterProbe); quiet.After(f.quietUntil) {
			f.quietUntil = quiet
		}
		f.mu.Unlock()
	}()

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
