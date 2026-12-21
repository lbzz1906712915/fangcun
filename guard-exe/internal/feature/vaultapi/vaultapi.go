package vaultapi

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/vault"
)

const (
	itemMax    = 500
	secretMax  = 1024 * 1024
	tokenTTL   = 600 * time.Second
	tokenLimit = 20
)

var categoryRe = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{0,63}$`)

type tokenMeta struct {
	device  string
	expires time.Time
}

type Service struct {
	mu     sync.Mutex
	tokens map[string]tokenMeta
}

func New() *Service { return &Service{tokens: map[string]tokenMeta{}} }

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/vault/items", "密钥库平铺清单（不含值）", s.handleItems)
	g.POST("/api/v1/vault/token", "签发密钥页一次性会话令牌", s.handleToken)
	g.POST("/api/v1/vault/item", "按 id 取一条密钥的完整值", s.handleItemGet)
	g.POST("/api/v1/vault/item/save", "新增或修改一条平铺密钥", s.handleItemSave)
	g.POST("/api/v1/vault/item/delete", "删一条密钥条目", s.handleItemDelete)
	g.POST("/api/v1/vault/import", "把历史分类密钥摊成平铺条目", s.handleImport)
	g.GET("/v1/secret", "列出密钥库全部分类", s.handleSecretList)
	g.GET("/v1/secret/{category}", "读取某一分类密钥", s.handleSecretGet)
	g.POST("/v1/secret/{category}", "保存某一分类密钥", s.handleSecretSet)
}

func randomHex(n int) string {
	b := make([]byte, n)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

func nowISO() string { return time.Now().UTC().Format("2006-01-02T15:04:05.000Z") }

func readDoc() map[string]any {
	var doc map[string]any
	_ = kernel.ReadJSON(vault.FilePath(), &doc)
	if doc == nil {
		doc = map[string]any{}
	}
	return doc
}

func writeDoc(doc map[string]any) error {
	doc["version"] = 1
	doc["updatedAt"] = nowISO()
	return kernel.WriteJSONAtomic(vault.FilePath(), doc, 0o600)
}

func itemsOf(doc map[string]any) []any {
	raw, _ := doc["items"].([]any)
	out := make([]any, 0, len(raw))
	for _, it := range raw {
		if m, ok := it.(map[string]any); ok {
			if id, _ := m["id"].(string); id != "" {
				out = append(out, m)
			}
		}
	}
	return out
}

func publicItem(m map[string]any) map[string]any {
	return map[string]any{
		"id": m["id"], "name": m["name"], "kind": m["kind"], "host": m["host"],
		"note": m["note"], "updatedAt": m["updatedAt"],
	}
}

func (s *Service) handleItems(w http.ResponseWriter, _ *http.Request) {
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := readDoc()
	items := itemsOf(doc)
	sort.SliceStable(items, func(i, j int) bool {
		a, _ := items[i].(map[string]any)
		b, _ := items[j].(map[string]any)
		an, _ := a["name"].(string)
		bn, _ := b["name"].(string)
		if an != bn {
			return an < bn
		}
		ai, _ := a["id"].(string)
		bi, _ := b["id"].(string)
		return ai < bi
	})
	pub := make([]map[string]any, 0, len(items))
	for _, it := range items {
		pub = append(pub, publicItem(it.(map[string]any)))
	}
	gateway.OK(w, map[string]any{"count": len(pub), "items": pub})
}

func (s *Service) handleToken(w http.ResponseWriter, r *http.Request) {
	device := r.Header.Get("X-Device-ID")
	s.mu.Lock()
	defer s.mu.Unlock()
	now := time.Now()
	for k, meta := range s.tokens {
		if !meta.expires.After(now) {
			delete(s.tokens, k)
		}
	}
	if len(s.tokens) >= tokenLimit {
		var oldest string
		var expires time.Time
		for k, meta := range s.tokens {
			if oldest == "" || meta.expires.Before(expires) {
				oldest, expires = k, meta.expires
			}
		}
		delete(s.tokens, oldest)
	}
	token := randomHex(24)
	s.tokens[token] = tokenMeta{device: device, expires: now.Add(tokenTTL)}
	gateway.OK(w, map[string]any{"token": token, "expiresIn": int(tokenTTL.Seconds())})
}

func (s *Service) checkToken(body map[string]any, headerDevice string) (string, string) {
	token, _ := body["token"].(string)
	device, _ := body["device"].(string)
	if device == "" {
		device = headerDevice
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	meta, ok := s.tokens[token]
	if !ok {
		return "", "VAULT_TOKEN_INVALID"
	}
	if !meta.expires.After(time.Now()) {
		delete(s.tokens, token)
		return "", "VAULT_TOKEN_EXPIRED"
	}
	if meta.device != device {
		return "", "VAULT_TOKEN_DEVICE"
	}
	return token, ""
}

func failToken(w http.ResponseWriter, code string) {
	switch code {
	case "VAULT_TOKEN_INVALID":
		gateway.Fail(w, http.StatusUnauthorized, code, "令牌无效或已过期，重新进一次密钥页")
	case "VAULT_TOKEN_EXPIRED":
		gateway.Fail(w, http.StatusUnauthorized, code, "令牌已过期，重新进一次密钥页")
	case "VAULT_TOKEN_DEVICE":
		gateway.Fail(w, http.StatusForbidden, code, "令牌不是这台设备签发的")
	default:
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "令牌无效")
	}
}

func decode(r *http.Request) (map[string]any, bool) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		return nil, false
	}
	return body, true
}

func (s *Service) handleItemGet(w http.ResponseWriter, r *http.Request) {
	body, ok := decode(r)
	if !ok {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	if _, code := s.checkToken(body, r.Header.Get("X-Device-ID")); code != "" {
		failToken(w, code)
		return
	}
	id, _ := body["id"].(string)
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, it := range itemsOf(readDoc()) {
		m := it.(map[string]any)
		if m["id"] == id {
			gateway.OK(w, map[string]any{"item": m})
			return
		}
	}
	gateway.Fail(w, http.StatusNotFound, "VAULT_ITEM_NOT_FOUND", "没有这个条目，可能已被删掉")
}

func textField(body map[string]any, label string, limit int, required bool) (string, bool) {
	v, ok := body[label]
	if !ok || v == nil {
		if required {
			return "", false
		}
		return "", true
	}
	s, ok := v.(string)
	if !ok || len([]rune(s)) > limit {
		return "", false
	}
	return s, true
}

func (s *Service) handleItemSave(w http.ResponseWriter, r *http.Request) {
	body, ok := decode(r)
	if !ok {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	if _, code := s.checkToken(body, r.Header.Get("X-Device-ID")); code != "" {
		failToken(w, code)
		return
	}
	name, ok1 := textField(body, "name", 80, true)
	name = strings.TrimSpace(name)
	kind, ok2 := textField(body, "kind", 24, false)
	host, ok3 := textField(body, "host", 200, false)
	account, ok4 := textField(body, "account", 200, false)
	secret, ok5 := textField(body, "secret", secretMax, false)
	note, ok6 := textField(body, "note", 500, false)
	if !ok1 || name == "" || !ok2 || !ok3 || !ok4 || !ok5 || !ok6 {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "条目字段缺失或超长")
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := readDoc()
	items := itemsOf(doc)
	if id, _ := body["id"].(string); id != "" {
		for _, it := range items {
			m := it.(map[string]any)
			if m["id"] == id {
				m["name"] = name
				m["kind"] = strings.TrimSpace(kind)
				m["host"] = strings.TrimSpace(host)
				m["account"] = account
				m["secret"] = secret
				m["note"] = note
				m["updatedAt"] = nowISO()
				if err := writeDoc(doc); err != nil {
					gateway.Fail(w, http.StatusInternalServerError, "VAULT_WRITE_FAILED", "密钥库写入失败")
					return
				}
				gateway.OK(w, map[string]any{"item": publicItem(m)})
				return
			}
		}
		gateway.Fail(w, http.StatusNotFound, "VAULT_ITEM_NOT_FOUND", "没有这个条目，可能已被删掉")
		return
	}
	if len(items) >= itemMax {
		gateway.Fail(w, http.StatusBadRequest, "VAULT_ITEM_LIMIT", "条目已达上限")
		return
	}
	now := nowISO()
	item := map[string]any{
		"id": randomHex(6), "name": name, "kind": strings.TrimSpace(kind), "host": strings.TrimSpace(host),
		"account": account, "secret": secret, "note": note, "createdAt": now, "updatedAt": now,
	}
	doc["items"] = append(items, item)
	if err := writeDoc(doc); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "VAULT_WRITE_FAILED", "密钥库写入失败")
		return
	}
	gateway.OK(w, map[string]any{"item": publicItem(item)})
}

func (s *Service) handleItemDelete(w http.ResponseWriter, r *http.Request) {
	body, ok := decode(r)
	if !ok {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	if _, code := s.checkToken(body, r.Header.Get("X-Device-ID")); code != "" {
		failToken(w, code)
		return
	}
	id, _ := body["id"].(string)
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := readDoc()
	items := itemsOf(doc)
	kept := make([]any, 0, len(items))
	for _, it := range items {
		m := it.(map[string]any)
		if m["id"] != id {
			kept = append(kept, m)
		}
	}
	if len(kept) == len(items) {
		gateway.Fail(w, http.StatusNotFound, "VAULT_ITEM_NOT_FOUND", "没有这个条目，可能已被删掉")
		return
	}
	doc["items"] = kept
	if err := writeDoc(doc); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "VAULT_WRITE_FAILED", "密钥库写入失败")
		return
	}
	gateway.OK(w, map[string]any{"removed": true})
}

func (s *Service) handleImport(w http.ResponseWriter, r *http.Request) {
	body, ok := decode(r)
	if !ok {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	if _, code := s.checkToken(body, r.Header.Get("X-Device-ID")); code != "" {
		failToken(w, code)
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := readDoc()
	cats, _ := doc["categories"].(map[string]any)
	items := itemsOf(doc)
	have := map[string]bool{}
	for _, it := range items {
		m := it.(map[string]any)
		n, _ := m["name"].(string)
		k, _ := m["kind"].(string)
		have[n+"\x00"+k] = true
	}
	names := make([]string, 0, len(cats))
	for k := range cats {
		names = append(names, k)
	}
	sort.Strings(names)
	imported, skipped := []string{}, []string{}
	for _, name := range names {
		if name == "llm" || name == "frp" {
			skipped = append(skipped, name)
			continue
		}
		entry, ok := cats[name].(map[string]any)
		if !ok {
			skipped = append(skipped, name)
			continue
		}
		if _, ok := entry["data"]; !ok {
			skipped = append(skipped, name)
			continue
		}
		if have[name+"\x00"+name] {
			skipped = append(skipped, name)
			continue
		}
		secret := ""
		if s, ok := entry["data"].(string); ok {
			secret = s
		} else if raw, err := json.MarshalIndent(entry["data"], "", "  "); err == nil {
			secret = string(raw)
		}
		if len([]rune(secret)) > secretMax {
			secret = string([]rune(secret)[:secretMax])
		}
		now := nowISO()
		updated, _ := entry["updatedAt"].(string)
		if updated == "" {
			updated = now
		}
		note, _ := entry["note"].(string)
		items = append(items, map[string]any{
			"id": randomHex(6), "name": name, "kind": name, "host": "", "account": "",
			"secret": secret, "note": note, "createdAt": updated, "updatedAt": now,
		})
		imported = append(imported, name)
	}
	if len(imported) > 0 {
		doc["items"] = items
		if err := writeDoc(doc); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "VAULT_WRITE_FAILED", "密钥库写入失败")
			return
		}
	}
	gateway.OK(w, map[string]any{"imported": imported, "skipped": skipped})
}

// ---- /v1/secret 分类配置 ----

func (s *Service) handleSecretList(w http.ResponseWriter, _ *http.Request) {
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := readDoc()
	cats, _ := doc["categories"].(map[string]any)
	names := make([]string, 0, len(cats))
	for k := range cats {
		names = append(names, k)
	}
	sort.Strings(names)
	items := make([]map[string]any, 0, len(names))
	for _, k := range names {
		entry, _ := cats[k].(map[string]any)
		items = append(items, map[string]any{"name": k, "updatedAt": entry["updatedAt"]})
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "count": len(items), "categories": items})
}

func (s *Service) handleSecretGet(w http.ResponseWriter, r *http.Request) {
	category := gateway.Param(r, "category")
	if !categoryRe.MatchString(category) {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "secret 分类不合法")
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := readDoc()
	cats, _ := doc["categories"].(map[string]any)
	entry, ok := cats[category].(map[string]any)
	if !ok {
		gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "exists": false, "category": category, "data": nil})
		return
	}
	out := map[string]any{"ok": true, "exists": true, "category": category, "updatedAt": entry["updatedAt"], "data": entry["data"]}
	if v, ok := entry["note"]; ok {
		out["note"] = v
	}
	if v, ok := entry["source"]; ok {
		out["source"] = v
	}
	gateway.WriteJSON(w, http.StatusOK, out)
}

func (s *Service) handleSecretSet(w http.ResponseWriter, r *http.Request) {
	category := gateway.Param(r, "category")
	if !categoryRe.MatchString(category) {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "secret 分类不合法")
		return
	}
	body, ok := decode(r)
	if !ok {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	data, ok := body["data"]
	if !ok {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "data 必须是对象或数组，且必填")
		return
	}
	switch data.(type) {
	case map[string]any, []any:
	default:
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "data 必须是对象或数组，且必填")
		return
	}
	note, ok1 := textField(body, "note", 4000, false)
	source, ok2 := textField(body, "source", 200, false)
	if !ok1 || !ok2 {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "note/source 超长或类型错误")
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := readDoc()
	cats, _ := doc["categories"].(map[string]any)
	if cats == nil {
		cats = map[string]any{}
		doc["categories"] = cats
	}
	entry := map[string]any{"updatedAt": nowISO(), "data": data}
	if _, exists := body["note"]; exists {
		entry["note"] = note
	}
	if _, exists := body["source"]; exists {
		entry["source"] = source
	}
	cats[category] = entry
	if category == "llm" {
		if d, ok := data.(map[string]any); ok {
			if _, ok := d["providers"].([]any); ok {
				doc["llm"] = map[string]any{"providers": d["providers"]}
			}
		}
	}
	if err := writeDoc(doc); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "VAULT_WRITE_FAILED", "密钥库写入失败")
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "exists": true, "category": category, "updatedAt": entry["updatedAt"]})
}
