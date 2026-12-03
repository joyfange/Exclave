package libexclavecore

// Per-connection tracking for the Android "Traffic > Active" page.
//
// The outbound tag and the sniffed destination are taken from the access
// message the dispatcher fills in (Detour / To) right before it records it
// with log.Record. A log handler wrapper installed after every core.New
// receives that record synchronously on the dispatching goroutine, so the
// values are copied without racing the dispatcher.

import (
	"sync"
	"sync/atomic"
	"time"

	applog "github.com/exclavenetwork/exclave-core/v5/app/log"
	commonlog "github.com/exclavenetwork/exclave-core/v5/common/log"
	v2rayNet "github.com/exclavenetwork/exclave-core/v5/common/net"
	"github.com/exclavenetwork/exclave-core/v5/common/session"
)

const maxClosedConnections = 500

// Connection is a snapshot of one tracked connection.
type Connection struct {
	Id          int64
	Uid         int32
	Network     string // tcp or udp
	Inbound     string // inbound tag, e.g. tun or dns-in
	Source      string // host:port
	Destination string // original destination host:port
	Domain      string // sniffed or routed domain, empty if none
	Protocol    string // sniffed protocol, e.g. tls, http, quic
	Outbound    string // outbound tag the connection was dispatched to
	Start       int64  // unix milliseconds
	End         int64  // unix milliseconds, 0 if still active
	Uplink      int64  // bytes
	Downlink    int64  // bytes
}

type ConnectionListener interface {
	UpdateConnection(c *Connection)
}

type trackedConn struct {
	id          int64
	uid         int32
	network     string
	inbound     string
	source      string
	destination string
	start       int64

	uplink   uint64
	downlink uint64
	end      int64

	access  *commonlog.AccessMessage
	content *session.Content

	mu       sync.Mutex
	outbound string
	domain   string
	protocol string
	closer   func()
}

func (c *trackedConn) onAccessMessage(msg *commonlog.AccessMessage) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(msg.Detour) > 0 {
		c.outbound = msg.Detour
	}
	if dest, ok := msg.To.(v2rayNet.Destination); ok && dest.Address != nil && dest.Address.Family().IsDomain() {
		c.domain = dest.Address.Domain()
	}
	if c.content != nil && len(c.content.Protocol) > 0 {
		c.protocol = c.content.Protocol
	}
}

func (c *trackedConn) snapshot() *Connection {
	c.mu.Lock()
	defer c.mu.Unlock()
	return &Connection{
		Id:          c.id,
		Uid:         c.uid,
		Network:     c.network,
		Inbound:     c.inbound,
		Source:      c.source,
		Destination: c.destination,
		Domain:      c.domain,
		Protocol:    c.protocol,
		Outbound:    c.outbound,
		Start:       c.start,
		End:         atomic.LoadInt64(&c.end),
		Uplink:      int64(atomic.LoadUint64(&c.uplink)),
		Downlink:    int64(atomic.LoadUint64(&c.downlink)),
	}
}

type connTracker struct {
	mu     sync.Mutex
	nextId int64
	active map[int64]*trackedConn
	closed []*trackedConn
}

func newConnTracker() *connTracker {
	return &connTracker{active: make(map[int64]*trackedConn)}
}

// accessTracker maps the access message pointer of a tracked connection to the connection.
var accessTracker sync.Map

func (t *connTracker) add(uid int32, network string, inbound string, source v2rayNet.Destination, destination v2rayNet.Destination, access *commonlog.AccessMessage, content *session.Content, closer func()) *trackedConn {
	c := &trackedConn{
		uid:         uid,
		network:     network,
		inbound:     inbound,
		source:      source.NetAddr(),
		destination: destination.NetAddr(),
		start:       time.Now().UnixMilli(),
		access:      access,
		content:     content,
		closer:      closer,
	}
	t.mu.Lock()
	t.nextId++
	c.id = t.nextId
	t.active[c.id] = c
	t.mu.Unlock()
	if access != nil {
		accessTracker.Store(access, c)
	}
	return c
}

func (t *connTracker) finish(c *trackedConn) {
	if c.access != nil {
		accessTracker.Delete(c.access)
	}
	atomic.StoreInt64(&c.end, time.Now().UnixMilli())
	c.mu.Lock()
	c.closer = nil
	c.content = nil
	c.mu.Unlock()
	t.mu.Lock()
	delete(t.active, c.id)
	// closed DNS queries would quickly push everything else out of the history
	if c.inbound != "dns-in" {
		t.closed = append(t.closed, c)
	}
	if len(t.closed) > maxClosedConnections {
		// drop the oldest without copying the whole history on every closed connection;
		// append reallocates (and frees the dropped prefix) only when the capacity runs out
		t.closed[0] = nil
		t.closed = t.closed[1:]
	}
	t.mu.Unlock()
}

func (t *connTracker) reset() {
	t.mu.Lock()
	t.closed = nil
	t.mu.Unlock()
}

// ReadConnections reports tracked connections. uid < 0 means all apps.
func (t *Tun2ray) ReadConnections(uid int32, includeActive bool, includeClosed bool, listener ConnectionListener) error {
	if t.tracker == nil {
		return nil
	}
	var list []*trackedConn
	t.tracker.mu.Lock()
	if includeActive {
		for _, c := range t.tracker.active {
			if uid < 0 || c.uid == uid {
				list = append(list, c)
			}
		}
	}
	if includeClosed {
		for _, c := range t.tracker.closed {
			if uid < 0 || c.uid == uid {
				list = append(list, c)
			}
		}
	}
	t.tracker.mu.Unlock()
	for _, c := range list {
		listener.UpdateConnection(c.snapshot())
	}
	return nil
}

// CloseConnection closes an active tracked connection by id.
func (t *Tun2ray) CloseConnection(id int64) bool {
	if t.tracker == nil {
		return false
	}
	t.tracker.mu.Lock()
	c := t.tracker.active[id]
	t.tracker.mu.Unlock()
	if c == nil {
		return false
	}
	c.mu.Lock()
	closer := c.closer
	c.mu.Unlock()
	if closer == nil {
		return false
	}
	closer()
	return true
}

type trackingLogHandler struct {
	next     commonlog.Handler
	instance *V2RayInstance
}

func (h *trackingLogHandler) Handle(msg commonlog.Message) {
	if accessMessage, ok := msg.(*commonlog.AccessMessage); ok {
		if c, found := accessTracker.Load(accessMessage); found {
			c.(*trackedConn).onAccessMessage(accessMessage)
		}
	} else if generalMessage, ok := msg.(*commonlog.GeneralMessage); ok && h.instance != nil {
		// Round 25: an outbound failing to reach its server is a hint for the balancer failover
		if failover := h.instance.getFailover(); failover != nil {
			failover.onLogMessage(generalMessage)
		}
	}
	if h.next != nil {
		h.next.Handle(msg)
	}
}

// wrapLogHandler re-registers the log handler that core.New just registered,
// wrapped so that access messages of tracked connections are observed.
func wrapLogHandler(instance *V2RayInstance) {
	if instance.core == nil {
		return
	}
	logInstance, ok := instance.core.GetFeature((*applog.Instance)(nil)).(*applog.Instance)
	if !ok || logInstance == nil {
		return
	}
	commonlog.RegisterHandler(&trackingLogHandler{next: logInstance, instance: instance})
}
