package stocks

import (
	"encoding/json"
	"io"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
)

type Service struct{}

func New() *Service { return &Service{} }

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/stocks/quotes", "A股实时报价", s.handleQuotes)
}

var stockSymbolRe = regexp.MustCompile(`(?i)^(sh|sz|bj)?[0-9]{6}$`)

func stockPrefix(s string) string {
	s = strings.ToLower(strings.TrimSpace(s))
	if strings.HasPrefix(s, "sh") || strings.HasPrefix(s, "sz") || strings.HasPrefix(s, "bj") {
		return s
	}
	switch {
	case strings.HasPrefix(s, "920"):
		return "bj" + s
	case strings.HasPrefix(s, "6"), strings.HasPrefix(s, "9"), strings.HasPrefix(s, "5"), strings.HasPrefix(s, "7"), strings.HasPrefix(s, "11"):
		return "sh" + s
	case strings.HasPrefix(s, "43"), strings.HasPrefix(s, "83"), strings.HasPrefix(s, "87"):
		return "bj" + s
	default:
		return "sz" + s
	}
}

func stockSession() string {
	now := time.Now().In(time.FixedZone("CST", 8*3600))
	if now.Weekday() == time.Saturday || now.Weekday() == time.Sunday {
		return "closed"
	}
	mins := now.Hour()*60 + now.Minute()
	if (mins >= 570 && mins <= 690) || (mins >= 780 && mins <= 900) {
		return "trading"
	}
	if mins < 570 {
		return "pre_open"
	}
	if mins < 930 {
		return "post_close_pending"
	}
	return "closed"
}

func fetchStock(symbol string) map[string]any {
	prefix := stockPrefix(symbol)
	code := prefix[2:]
	market := "0"
	if strings.HasPrefix(prefix, "sh") {
		market = "1"
	}
	u := "https://push2.eastmoney.com/api/qt/stock/get?secid=" + market + "." + code + "&fields=f43,f58,f60,f169,f170,f46,f44,f45"
	req, _ := http.NewRequest("GET", u, nil)
	req.Header.Set("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36")
	resp, err := (&http.Client{Timeout: 4 * time.Second}).Do(req)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return nil
	}
	var doc map[string]any
	if json.Unmarshal(raw, &doc) != nil {
		return nil
	}
	d, _ := doc["data"].(map[string]any)
	if d == nil {
		return nil
	}
	num := func(k string) any {
		v, ok := d[k].(float64)
		if !ok {
			return nil
		}
		return float64(int64(v/100*1000+0.5)) / 1000
	}
	name, _ := d["f58"].(string)
	return map[string]any{
		"symbol": strings.TrimPrefix(prefix, prefix[:2]), "name": name,
		"price": num("f43"), "preClose": num("f60"), "change": num("f169"), "pct": num("f170"),
		"open": num("f46"), "high": num("f44"), "low": num("f45"),
		"time": nil, "channel": "eastmoney",
	}
}

func (s *Service) handleQuotes(w http.ResponseWriter, r *http.Request) {
	raw := strings.TrimSpace(r.URL.Query().Get("symbols"))
	if raw == "" {
		raw = strings.TrimSpace(r.URL.Query().Get("symbol"))
	}
	if raw == "" {
		gateway.Fail(w, http.StatusBadRequest, "invalid_symbol", "symbols 必填：逗号分隔的 6 位 A 股代码")
		return
	}
	seen := map[string]bool{}
	var codes []string
	for _, item := range regexp.MustCompile(`[,\s]+`).Split(raw, -1) {
		item = strings.TrimSpace(item)
		if item == "" {
			continue
		}
		if !stockSymbolRe.MatchString(item) {
			gateway.Fail(w, http.StatusBadRequest, "invalid_symbol", "symbol 必须是 6 位 A 股代码，可带 sh/sz/bj 前缀："+item)
			return
		}
		c := strings.ToLower(item)
		if len(c) > 6 {
			c = c[2:]
		}
		if !seen[c] {
			seen[c] = true
			codes = append(codes, c)
		}
	}
	if len(codes) == 0 {
		gateway.Fail(w, http.StatusBadRequest, "invalid_symbol", "symbols 必填")
		return
	}
	if len(codes) > 50 {
		gateway.Fail(w, http.StatusBadRequest, "invalid_symbol", "一次最多查 50 只")
		return
	}
	items := make([]map[string]any, len(codes))
	var wg sync.WaitGroup
	sem := make(chan bool, 8)
	for i, c := range codes {
		wg.Add(1)
		go func(idx int, code string) {
			defer wg.Done()
			sem <- true
			defer func() { <-sem }()
			it := fetchStock(code)
			if it != nil {
				it["symbol"] = code
				items[idx] = it
			}
		}(i, c)
	}
	wg.Wait()
	out := make([]map[string]any, 0, len(items))
	for _, it := range items {
		if it != nil {
			out = append(out, it)
		}
	}
	now := time.Now().In(time.FixedZone("CST", 8*3600)).Format("2006-01-02 15:04:05")
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "items": out, "fetchedAt": now, "session": stockSession(),
	})
}
