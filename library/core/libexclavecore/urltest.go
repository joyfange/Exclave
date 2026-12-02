/*
Copyright (C) 2021 by nekohasekai <contact-sagernet@sekai.icu>

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package libexclavecore

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"net/http/httptrace"
	"time"

	"github.com/exclavenetwork/exclave-core/v5/common/net"
	"github.com/exclavenetwork/exclave-core/v5/common/session"
)

// UrlTest measures a node the way NekoBox does (libneko speedtest, UrlTestStandard_RTT):
// two requests on one kept-alive connection within one timeout. The first request pays for
// the server DNS lookup, the proxy handshake and the TLS handshake; the reported latency is
// the second request only (request written -> first response byte), i.e. the real round trip.
// Any HTTP response (incl. redirects) counts as reachable. If the first request got a response
// but the second fails, the node is still reported reachable with the first request's time.
// Round 22 (upstream 0.17.73 merge): upstream added the unifiedDelay parameter ("unified delay",
// a second request on the kept-alive connection). This copy already always measures that way
// (see above), so the flag is accepted for API compatibility and does not change the result.
func UrlTest(instance *V2RayInstance, inbound string, link string, timeout int32, unifiedDelay bool) (int32, error) {
	_ = unifiedDelay
	transport := &http.Transport{
		ForceAttemptHTTP2:   true,
		TLSHandshakeTimeout: time.Duration(timeout) * time.Millisecond,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			dest, err := net.ParseDestination(fmt.Sprintf("%s:%s", network, addr))
			if err != nil {
				return nil, err
			}
			if inbound != "" {
				ctx = session.ContextWithInbound(ctx, &session.Inbound{Tag: inbound})
			}
			return instance.dial(ctx, dest)
		},
	}
	defer transport.CloseIdleConnections()
	httpClient := &http.Client{
		Transport: transport,
		CheckRedirect: func(_ *http.Request, _ []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeout)*time.Millisecond)
	defer cancel()

	first, _, err := urlTestOnce(ctx, httpClient, link)
	if err != nil {
		return 0, err
	}
	total, rtt, err := urlTestOnce(ctx, httpClient, link)
	if err != nil {
		return int32(first.Milliseconds()), nil
	}
	if rtt <= 0 {
		rtt = total
	}
	return int32(rtt.Milliseconds()), nil
}

// urlTestOnce returns the total request time and the time from request written to first response byte.
func urlTestOnce(ctx context.Context, httpClient *http.Client, link string) (time.Duration, time.Duration, error) {
	var wrote, firstByte time.Time
	trace := &httptrace.ClientTrace{
		WroteHeaders:         func() { wrote = time.Now() },
		GotFirstResponseByte: func() { firstByte = time.Now() },
	}
	req, err := http.NewRequestWithContext(httptrace.WithClientTrace(ctx, trace), "GET", link, nil)
	if err != nil {
		return 0, 0, err
	}
	start := time.Now()
	resp, err := httpClient.Do(req)
	if err != nil {
		return 0, 0, err
	}
	// drain (generate_204 has no body) so the connection can be reused by the second request
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 64*1024))
	resp.Body.Close()
	total := time.Since(start)
	var rtt time.Duration
	if !wrote.IsZero() && firstByte.After(wrote) {
		rtt = firstByte.Sub(wrote)
	}
	return total, rtt, nil
}
