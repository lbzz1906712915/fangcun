// Package auth 给方寸守护提供设备令牌校验与手机配对。
//
// 主机是唯一的发证方：客户端（手机）拿到随机令牌，主机只存哈希，并把哈希表同步给
// 子机；子机本地校验，主机离线也不影响手机直连。子机自己另有机器令牌用于连主机。
package auth

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const (
	KindLocal  = "local"
	KindClient = "client"
	KindNode   = "node"

	pairCodeTTL        = 5 * time.Minute
	pairCodeLen        = 8
	pairCodeAlphabet   = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
	clientAllowlistTTL = 7 * 24 * time.Hour
)

type Client struct {
	ID        string `json:"id"`
	Name      string `json:"name,omitempty"`
	Platform  string `json:"platform,omitempty"`
	TokenHash string `json:"tokenHash"`
	CreatedAt string `json:"createdAt,omitempty"`
}

type Node struct {
	ID        string `json:"id"`
	Name      string `json:"name,omitempty"`
	Token     string `json:"token,omitempty"`
	TokenHash string `json:"tokenHash"`
	Delivered bool   `json:"delivered"`
	CreatedAt string `json:"createdAt,omitempty"`
}

type stateFile struct {
	Clients    []Client `json:"clients"`
	Nodes      []Node   `json:"nodes,omitempty"`
	NodeID     string   `json:"nodeId,omitempty"`
	NodeToken  string   `json:"nodeToken,omitempty"`
	LastSyncAt int64    `json:"lastSyncAt,omitempty"`
}

type Principal struct {
	Kind string
	ID   string
	Name string
}

type Service struct {
	mu            sync.Mutex
	path          string
	lite          bool
	state         stateFile
	codes         map[string]time.Time
	hostBase      func() string
	selfRoutes    func() []map[string]any
	knownPeer     func(string) bool
	log           *kernel.Logger
	bus           *kernel.Bus
	client        *http.Client
	lastPairError string
}

func New(path string, lite bool, bus *kernel.Bus, logger *kernel.Logger) (*Service, error) {
	s := &Service{
		path: path, lite: lite, codes: map[string]time.Time{},
		bus: bus, log: logger,
		client: &http.Client{Timeout: 12 * time.Second},
	}
	if raw, err := os.ReadFile(path); err == nil && len(bytes.TrimSpace(raw)) > 0 {
		if err := json.Unmarshal(raw, &s.state); err != nil {
			return nil, fmt.Errorf("读取鉴权状态失败: %w", err)
		}
	}
	if s.state.Clients == nil {
		s.state.Clients = []Client{}
	}
	if lite && s.state.LastSyncAt == 0 {
		// 旧版 auth.json 没有同步时间：从升级这一刻开始计时，避免立刻判过期。
		s.state.LastSyncAt = time.Now().Unix()
		if err := s.saveLocked(); err != nil {
			return nil, err
		}
	}
	return s, nil
}

func (s *Service) SetHostBase(fn func() string)             { s.hostBase = fn }
func (s *Service) SetSelfRoutes(fn func() []map[string]any) { s.selfRoutes = fn }
func (s *Service) SetKnownPeerLookup(fn func(string) bool)  { s.knownPeer = fn }

func (s *Service) Lite() bool { return s.lite }

func (s *Service) saveLocked() error {
	return kernel.WriteJSONAtomic(s.path, s.state, 0o600)
}

func randomToken() string {
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return base64.RawURLEncoding.EncodeToString(b)
}

func hashToken(token string) string {
	sum := sha256.Sum256([]byte(strings.TrimSpace(token)))
	return hex.EncodeToString(sum[:])
}

func sameHash(a, b string) bool {
	return len(a) == len(b) && subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}

func randomCode() string {
	b := make([]byte, pairCodeLen)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	out := make([]byte, pairCodeLen)
	for i, v := range b {
		out[i] = pairCodeAlphabet[int(v)%len(pairCodeAlphabet)]
	}
	return string(out)
}

// NormalizeCode 把用户手动输入的配对码统一成大写去分隔符的形式。
func NormalizeCode(raw string) string {
	raw = strings.ToUpper(strings.TrimSpace(raw))
	raw = strings.ReplaceAll(raw, " ", "")
	raw = strings.ReplaceAll(raw, "-", "")
	return raw
}

// readOnlyTokenPath 只允许这些只读媒体/静态资源用 ?token=，给发不了请求头的
// MediaPlayer/系统浏览器用；其他接口一律只认 Authorization 头或安全 Cookie。
func readOnlyTokenPath(method, path string) bool {
	if method != http.MethodGet && method != http.MethodHead {
		return false
	}
	switch path {
	case "/api/v1/files/raw", "/api/v1/files/preview":
		return true
	}
	return strings.HasPrefix(path, "/h5/")
}

func bearerToken(r *http.Request) string {
	h := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(h) >= 7 && strings.EqualFold(h[:7], "Bearer ") {
		return strings.TrimSpace(h[7:])
	}
	path := strings.TrimSuffix(r.URL.Path, "/")
	if readOnlyTokenPath(r.Method, path) {
		if tok := strings.TrimSpace(r.URL.Query().Get("token")); tok != "" {
			return tok
		}
	}
	if c, err := r.Cookie("fangcun_token"); err == nil && strings.TrimSpace(c.Value) != "" {
		return strings.TrimSpace(c.Value)
	}
	return strings.TrimSpace(h)
}

func (s *Service) Authenticate(token string) (Principal, bool) {
	token = strings.TrimSpace(token)
	if token == "" {
		return Principal{}, false
	}
	h := hashToken(token)
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, c := range s.state.Clients {
		if sameHash(c.TokenHash, h) {
			if s.lite && s.state.LastSyncAt > 0 && time.Since(time.Unix(s.state.LastSyncAt, 0)) > clientAllowlistTTL {
				return Principal{}, false
			}
			return Principal{Kind: KindClient, ID: c.ID, Name: c.Name}, true
		}
	}
	if s.lite {
		if s.state.NodeToken != "" && subtle.ConstantTimeCompare([]byte(s.state.NodeToken), []byte(token)) == 1 {
			return Principal{Kind: KindNode, ID: s.state.NodeID}, true
		}
		return Principal{}, false
	}
	for _, n := range s.state.Nodes {
		if sameHash(n.TokenHash, h) {
			return Principal{Kind: KindNode, ID: n.ID, Name: n.Name}, true
		}
	}
	return Principal{}, false
}

// NodeTokenFor 主机查某台子机的机器令牌（主机调用子机的更新推送/模块分发/隧道读取）。
func (s *Service) NodeTokenFor(id string) string {
	if s.lite {
		return ""
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, n := range s.state.Nodes {
		if n.ID == strings.TrimSpace(id) {
			return n.Token
		}
	}
	return ""
}

// NewPairCode 只在主机本地调用（托盘打开的 /pair 页面或已认证子机请求）。
func (s *Service) NewPairCode() (string, error) {
	if s.lite {
		return "", errors.New("子机不直接发配对码")
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	now := time.Now()
	for k, exp := range s.codes {
		if now.After(exp) {
			delete(s.codes, k)
		}
	}
	if len(s.codes) >= 32 {
		return "", errors.New("配对码过多，请稍后再试")
	}
	code := randomCode()
	s.codes[code] = now.Add(pairCodeTTL)
	return code, nil
}

func (s *Service) Claim(code, id, name, platform string) (token string, client Client, err error) {
	if s.lite {
		return "", Client{}, errors.New("子机请通过主机配对")
	}
	code = NormalizeCode(code)
	id = strings.TrimSpace(id)
	name = strings.TrimSpace(name)
	platform = strings.TrimSpace(platform)
	if id == "" {
		return "", Client{}, errors.New("缺少设备标识")
	}
	if len(id) > 120 || len(name) > 80 || len(platform) > 40 {
		return "", Client{}, errors.New("设备信息过长")
	}
	if code == "" {
		return "", Client{}, errors.New("缺少配对码")
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	exp, ok := s.codes[code]
	if !ok {
		return "", Client{}, errors.New("配对码不对或已使用")
	}
	if time.Now().After(exp) {
		delete(s.codes, code)
		return "", Client{}, errors.New("配对码已过期，请在电脑上重新打开配对页")
	}
	delete(s.codes, code)
	token = randomToken()
	client = Client{
		ID: id, Name: name, Platform: platform,
		TokenHash: hashToken(token),
		CreatedAt: time.Now().UTC().Format(time.RFC3339),
	}
	replaced := false
	for i := range s.state.Clients {
		if s.state.Clients[i].ID == id {
			s.state.Clients[i] = client
			replaced = true
			break
		}
	}
	if !replaced {
		s.state.Clients = append(s.state.Clients, client)
	}
	if err := s.saveLocked(); err != nil {
		return "", Client{}, err
	}
	if s.bus != nil {
		s.bus.Publish("auth.changed", map[string]any{"id": id})
	}
	return token, client, nil
}

func (s *Service) RevokeClient(id string) bool {
	id = strings.TrimSpace(id)
	if id == "" {
		return false
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	out := s.state.Clients[:0]
	found := false
	for _, c := range s.state.Clients {
		if c.ID == id {
			found = true
			continue
		}
		out = append(out, c)
	}
	if !found {
		return false
	}
	s.state.Clients = out
	_ = s.saveLocked()
	if s.bus != nil {
		s.bus.Publish("auth.changed", map[string]any{"id": id, "revoked": true})
	}
	return true
}

// AuthorizeNodeConnect 校验 /api/v1/peers/connect：
// - 带有效机器令牌且 id 对得上：直接放行；
// - 没带令牌但主机认识这台旧子机（peers.json 里有）：生成令牌并返回，只在首次迁移时交付一次。
func (s *Service) AuthorizeNodeConnect(token, id, name string) (allowed bool, pendingToken string) {
	if s.lite {
		return false, ""
	}
	id = strings.TrimSpace(id)
	if id == "" {
		return false, ""
	}
	if strings.TrimSpace(token) != "" {
		p, ok := s.Authenticate(token)
		if !ok || p.Kind != KindNode || p.ID != id {
			return false, ""
		}
		return true, ""
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for i := range s.state.Nodes {
		if s.state.Nodes[i].ID != id {
			continue
		}
		if s.state.Nodes[i].Delivered {
			return false, ""
		}
		return true, s.state.Nodes[i].Token
	}
	if s.knownPeer == nil || !s.knownPeer(id) {
		return false, ""
	}
	tokenPlain := randomToken()
	s.state.Nodes = append(s.state.Nodes, Node{
		ID: id, Name: strings.TrimSpace(name), Token: tokenPlain, TokenHash: hashToken(tokenPlain),
		Delivered: false, CreatedAt: time.Now().UTC().Format(time.RFC3339),
	})
	if err := s.saveLocked(); err != nil {
		if s.log != nil {
			s.log.Printf("保存子机迁移令牌失败: %v", err)
		}
		return false, ""
	}
	return true, tokenPlain
}

func (s *Service) MarkNodeDelivered(id string) {
	if s.lite {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for i := range s.state.Nodes {
		if s.state.Nodes[i].ID == id {
			s.state.Nodes[i].Delivered = true
			_ = s.saveLocked()
			return
		}
	}
}

func (s *Service) Allowlist() (clients []Client) {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := make([]Client, len(s.state.Clients))
	copy(out, s.state.Clients)
	return out
}

func (s *Service) SetNodeIdentity(id, token string) error {
	if !s.lite {
		return nil
	}
	id = strings.TrimSpace(id)
	token = strings.TrimSpace(token)
	if id == "" || token == "" {
		return errors.New("缺少子机身份或令牌")
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.state.NodeID == id && s.state.NodeToken == token {
		return nil
	}
	s.state.NodeID = id
	s.state.NodeToken = token
	return s.saveLocked()
}

func (s *Service) NodeToken() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.state.NodeToken
}

func (s *Service) NodeID() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.state.NodeID
}

func (s *Service) applyAllowlist(clients []Client) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if clients == nil {
		clients = []Client{}
	}
	now := time.Now().Unix()
	changed := !sameClients(s.state.Clients, clients) || now-s.state.LastSyncAt > 60
	if !changed {
		s.state.LastSyncAt = now
		return
	}
	s.state.Clients = clients
	s.state.LastSyncAt = now
	if err := s.saveLocked(); err != nil && s.log != nil {
		s.log.Printf("保存子机令牌表失败: %v", err)
	}
}

func sameClients(a, b []Client) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i].ID != b[i].ID || a[i].TokenHash != b[i].TokenHash || a[i].Name != b[i].Name {
			return false
		}
	}
	return true
}

// SyncFromHost 子机凭机器令牌拉取主机的手机令牌哈希表与主机令牌。
func (s *Service) SyncFromHost(ctx context.Context) error {
	if !s.lite || s.hostBase == nil {
		return nil
	}
	base := strings.TrimRight(strings.TrimSpace(s.hostBase()), "/")
	token := s.NodeToken()
	if base == "" || token == "" {
		return errors.New("子机尚未取得机器令牌")
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, base+"/api/v1/auth/allowlist", nil)
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Accept", "application/json")
	resp, err := s.client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("主机返回 HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	var doc struct {
		Clients []Client `json:"clients"`
	}
	if err := json.Unmarshal(raw, &doc); err != nil {
		return err
	}
	s.applyAllowlist(doc.Clients)
	return nil
}

func (s *Service) requestHostPairCode(ctx context.Context) (string, error) {
	if s.hostBase == nil {
		return "", errors.New("未配置主机地址")
	}
	base := strings.TrimRight(strings.TrimSpace(s.hostBase()), "/")
	token := s.NodeToken()
	if base == "" || token == "" {
		return "", errors.New("子机尚未与主机配对，请先让主机识别这台子机")
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, base+"/api/v1/auth/pair/new", strings.NewReader("{}"))
	if err != nil {
		return "", err
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Content-Type", "application/json")
	resp, err := s.client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return "", fmt.Errorf("主机返回 HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	var doc struct {
		Code string `json:"code"`
	}
	if err := json.Unmarshal(raw, &doc); err != nil || strings.TrimSpace(doc.Code) == "" {
		return "", errors.New("主机没有返回配对码")
	}
	return strings.TrimSpace(doc.Code), nil
}

func (s *Service) forwardClaim(ctx context.Context, body []byte) ([]byte, int, error) {
	if s.hostBase == nil {
		return nil, 502, errors.New("未配置主机地址")
	}
	base := strings.TrimRight(strings.TrimSpace(s.hostBase()), "/")
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, base+"/api/v1/auth/pair/claim", bytes.NewReader(body))
	if err != nil {
		return nil, 502, err
	}
	req.Header.Set("Content-Type", "application/json")
	if tok := s.NodeToken(); tok != "" {
		req.Header.Set("Authorization", "Bearer "+tok)
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return nil, 502, err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	return raw, resp.StatusCode, nil
}

func (s *Service) rememberClaimed(raw []byte) {
	var doc struct {
		Token  string `json:"token"`
		Client Client `json:"client"`
	}
	if json.Unmarshal(raw, &doc) != nil || strings.TrimSpace(doc.Token) == "" {
		return
	}
	if doc.Client.TokenHash == "" {
		doc.Client.TokenHash = hashToken(doc.Token)
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.state.LastSyncAt = time.Now().Unix()
	for i := range s.state.Clients {
		if s.state.Clients[i].ID == doc.Client.ID {
			s.state.Clients[i] = doc.Client
			_ = s.saveLocked()
			return
		}
	}
	s.state.Clients = append(s.state.Clients, doc.Client)
	_ = s.saveLocked()
}

// Register 挂上鉴权与配对接口；调用方还需要给普通请求套上 Wrap。
func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/pair", "显示配对二维码与配对码（仅本机可生成）", s.handlePairPage)
	g.GET("/api/v1/auth/status", "鉴权状态", s.handleStatus)
	g.POST("/api/v1/auth/pair/new", "子机向主机申请一个一次性配对码", s.handlePairNew)
	g.POST("/api/v1/auth/pair/claim", "手机用一次性配对码换取设备令牌", s.handlePairClaim)
	if !s.lite {
		g.GET("/api/v1/auth/allowlist", "子机拉取手机令牌哈希表", s.handleAllowlist)
		g.GET("/api/v1/auth/clients", "已配对手机列表", s.handleClients)
		g.DELETE("/api/v1/auth/clients/{id}", "吊销已配对手机的令牌", s.handleRevoke)
	}
}

type ctxKey string

const (
	ctxPrincipal ctxKey = "fangcun-auth-principal"
	ctxTunnel    ctxKey = "fangcun-auth-via-tunnel"
)

func PrincipalFrom(ctx context.Context) (Principal, bool) {
	p, ok := ctx.Value(ctxPrincipal).(Principal)
	return p, ok
}

func IsViaTunnel(r *http.Request) bool {
	v, _ := r.Context().Value(ctxTunnel).(bool)
	return v
}

func isLoopback(remote string) bool {
	host, _, err := net.SplitHostPort(remote)
	if err != nil {
		host = remote
	}
	ip := net.ParseIP(host)
	return host == "localhost" || (ip != nil && ip.IsLoopback())
}

func isLocalDirect(r *http.Request) bool {
	return !IsViaTunnel(r) && isLoopback(r.RemoteAddr) && gateway.IsLocalHostname(r.Host)
}

// enrolled 子机只有拿到主机发的机器令牌后才算入网；未入网时只允许本机回环访问和公开探测/配对页，
// 不再对局域网/公网放行管理接口。
func (s *Service) enrolled() bool {
	if !s.lite {
		return true
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	return strings.TrimSpace(s.state.NodeToken) != ""
}

// nodePathAllowed 机器令牌只给主机↔子机之间的少量链路接口，拿到一台子机的令牌不能反过来
// 调主机文件/聊天等其他接口。
func nodePathAllowed(lite bool, method, path string) bool {
	if lite {
		switch {
		case method == http.MethodGet && path == "/api/v1/tunnel":
			return true
		case method == http.MethodPost && path == "/api/v1/update/push":
			return true
		case method == http.MethodPost && path == "/api/v1/modules/apply":
			return true
		case method == http.MethodPost && path == "/api/v1/update/apply":
			return true
		}
		return false
	}
	switch {
	case method == http.MethodPost && path == "/api/v1/peers/routes":
		return true
	case method == http.MethodGet && path == "/api/v1/auth/allowlist":
		return true
	case method == http.MethodPost && path == "/api/v1/auth/pair/new":
		return true
	}
	return false
}

func publicPath(method, path string) bool {
	if method == http.MethodOptions {
		return true
	}
	readOnly := method == http.MethodGet || method == http.MethodHead
	if readOnly && (path == "/" || strings.HasPrefix(path, "/dl/") || strings.HasPrefix(path, "/h5/") || strings.HasPrefix(path, "/s/")) {
		return true
	}
	// 网页入口反代的是各 App 自己的页面和接口，登录态由各 App 自己校验，这里不再套设备令牌。
	if path == "/hetu" || strings.HasPrefix(path, "/hetu/") {
		return true
	}
	// 书签不绑设备令牌：浏览器 App 不参与配对也能直接读写。
	if strings.HasPrefix(path, "/api/v1/browser/bookmarks") &&
		(method == http.MethodGet || method == http.MethodHead || method == http.MethodPost) {
		return true
	}
	// 面板账号用于客户端直接登录 88FRP 拉当前隧道节点；处理器只放行本机/内网未配对请求。
	if method == http.MethodGet && path == "/api/v1/tunnel/panel-access" {
		return true
	}
	// 浏览器的 H5 应用清单与离线包不绑设备令牌，和书签一样未配对也能直接拉取。
	if method == http.MethodGet && (path == "/api/v1/h5/tools" || path == "/api/v1/h5/pull") {
		return true
	}
	switch path {
	case "/pair", "/help", "/api/v1/help", "/health",
		"/api/v1/auth/status", "/api/v1/auth/pair/claim", "/api/v1/peers/connect":
		return true
	case "/api/v1/discovery", "/.well-known/guard.json":
		return readOnly
	case "/api/v1/tunnel/speed-probe":
		return readOnly
	}
	return false
}

// Wrap 给网关套上鉴权。main 入口 bypassLoopback=true（frp 已改走单独的隧道入口），
// 隧道入口 bypassLoopback=false 且 viaTunnel=true，绝不放行回环来源。
func (s *Service) Wrap(next http.Handler, bypassLoopback, viaTunnel bool) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if viaTunnel {
			ctx := context.WithValue(r.Context(), ctxTunnel, true)
			r = r.WithContext(ctx)
		}
		if origin := strings.TrimSpace(r.Header.Get("Origin")); origin != "" && !gateway.OriginAllowed(origin, r.Host) {
			gateway.Fail(w, http.StatusForbidden, "bad-origin", "不允许的跨域来源")
			return
		}
		path := strings.TrimSuffix(r.URL.Path, "/")
		if path == "" {
			path = "/"
		}
		localTrusted := bypassLoopback && !viaTunnel && isLoopback(r.RemoteAddr) && gateway.IsLocalHostname(r.Host) &&
			gateway.OriginAllowed(r.Header.Get("Origin"), r.Host)
		enforcing := s.enrolled()
		if !enforcing {
			// 未入网子机：本机回环免令牌，公开探测/配对页照常，其余局域网/公网管理接口一律拒绝。
			if localTrusted {
				r = r.WithContext(context.WithValue(r.Context(), ctxPrincipal, Principal{Kind: KindLocal, ID: "local"}))
				next.ServeHTTP(w, r)
				return
			}
			if !publicPath(r.Method, path) {
				gateway.Fail(w, http.StatusUnauthorized, "unpaired-node", "子机尚未与主机配对入网，管理接口暂不开放")
				return
			}
			if token := bearerToken(r); token != "" {
				if p, ok := s.Authenticate(token); ok {
					r = r.WithContext(context.WithValue(r.Context(), ctxPrincipal, p))
				}
			}
			next.ServeHTTP(w, r)
			return
		}
		if !publicPath(r.Method, path) {
			if localTrusted {
				ctx := context.WithValue(r.Context(), ctxPrincipal, Principal{Kind: KindLocal, ID: "local"})
				next.ServeHTTP(w, r.WithContext(ctx))
				return
			}
			token := bearerToken(r)
			p, ok := s.Authenticate(token)
			if !ok {
				gateway.Fail(w, http.StatusUnauthorized, "unauthorized", "需要配对令牌：请在方寸后端托盘右键「配对」或用配对码连接")
				return
			}
			if p.Kind == KindNode && !nodePathAllowed(s.lite, r.Method, path) {
				gateway.Fail(w, http.StatusForbidden, "node-scope", "机器令牌不能访问这个接口")
				return
			}
			ctx := context.WithValue(r.Context(), ctxPrincipal, p)
			next.ServeHTTP(w, r.WithContext(ctx))
			return
		}
		if token := bearerToken(r); token != "" {
			if p, ok := s.Authenticate(token); ok {
				r = r.WithContext(context.WithValue(r.Context(), ctxPrincipal, p))
			}
		} else if localTrusted {
			r = r.WithContext(context.WithValue(r.Context(), ctxPrincipal, Principal{Kind: KindLocal, ID: "local"}))
		}
		next.ServeHTTP(w, r)
	})
}

func (s *Service) handleStatus(w http.ResponseWriter, r *http.Request) {
	clients := s.Allowlist()
	gateway.OK(w, map[string]any{
		"required": true, "lite": s.lite, "paired": len(clients) > 0,
		"authenticated": func() bool { _, ok := PrincipalFrom(r.Context()); return ok }(),
	})
}

func (s *Service) handlePairNew(w http.ResponseWriter, r *http.Request) {
	if s.lite {
		gateway.Fail(w, http.StatusNotImplemented, "lite", "子机不直接发配对码")
		return
	}
	p, ok := PrincipalFrom(r.Context())
	if !ok || p.Kind != KindNode {
		gateway.Fail(w, http.StatusForbidden, "forbidden", "只有已认证的子机可以申请配对码")
		return
	}
	code, err := s.NewPairCode()
	if err != nil {
		gateway.Fail(w, http.StatusTooManyRequests, "pair-busy", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"code": code, "expiresIn": int(pairCodeTTL.Seconds())})
}

func (s *Service) handlePairClaim(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Code     string `json:"code"`
		ID       string `json:"id"`
		Name     string `json:"name"`
		Platform string `json:"platform"`
	}
	body, err := io.ReadAll(io.LimitReader(r.Body, 1<<20))
	if err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-body", err.Error())
		return
	}
	if err := json.Unmarshal(body, &in); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", "要 {code,id,name,platform}")
		return
	}
	if s.lite {
		raw, status, err := s.forwardClaim(r.Context(), body)
		if err != nil {
			gateway.Fail(w, http.StatusBadGateway, "host-unreachable", "主机不可达，配对失败："+err.Error())
			return
		}
		if status >= 200 && status < 300 {
			s.rememberClaimed(raw)
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.WriteHeader(status)
		_, _ = w.Write(raw)
		return
	}
	token, client, err := s.Claim(in.Code, in.ID, in.Name, in.Platform)
	if err != nil {
		gateway.Fail(w, http.StatusBadRequest, "pair-failed", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"token": token, "client": client})
}

func (s *Service) handleAllowlist(w http.ResponseWriter, r *http.Request) {
	if s.lite {
		gateway.Fail(w, http.StatusNotFound, "not-found", "子机没有令牌表")
		return
	}
	p, ok := PrincipalFrom(r.Context())
	if !ok || p.Kind != KindNode {
		gateway.Fail(w, http.StatusForbidden, "forbidden", "只有子机可以拉取令牌表")
		return
	}
	clients := s.Allowlist()
	gateway.OK(w, map[string]any{"clients": clients})
}

func (s *Service) handleClients(w http.ResponseWriter, r *http.Request) {
	if s.lite {
		gateway.Fail(w, http.StatusNotFound, "not-found", "子机没有手机列表")
		return
	}
	clients := s.Allowlist()
	gateway.OK(w, map[string]any{"clients": clients})
}

func (s *Service) handleRevoke(w http.ResponseWriter, r *http.Request) {
	if s.lite {
		gateway.Fail(w, http.StatusNotFound, "not-found", "子机不能吊销手机")
		return
	}
	id := gateway.Param(r, "id")
	if !s.RevokeClient(id) {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这台已配对设备")
		return
	}
	gateway.OK(w, map[string]any{"ok": true, "id": id})
}
