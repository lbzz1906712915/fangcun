package gateway

import (
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestFallbackRouteYieldsToPrefixHandler(t *testing.T) {
	gw := New("test", "0", "full", nil, nil)
	gw.HandleFallback(http.MethodGet, "/api/v1/files/content", "core fallback", func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write([]byte("fallback"))
	})
	gw.HandlePrefix("/api/v1/files", "files module", http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write([]byte("module"))
	}))

	rec := httptest.NewRecorder()
	gw.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/v1/files/content?path=x", nil))
	if rec.Body.String() != "module" {
		t.Fatalf("prefix handler should win, got %q", rec.Body.String())
	}

	gw.RemovePrefix("/api/v1/files")
	rec = httptest.NewRecorder()
	gw.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/v1/files/content?path=x", nil))
	if rec.Body.String() != "fallback" {
		t.Fatalf("fallback should serve when module is absent, got %q", rec.Body.String())
	}
}

func TestExactRouteStillPrecedesPrefix(t *testing.T) {
	gw := New("test", "0", "full", nil, nil)
	gw.GET("/api/v1/files/content", "exact", func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write([]byte("exact"))
	})
	gw.HandlePrefix("/api/v1/files", "files module", http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write([]byte("module"))
	}))
	rec := httptest.NewRecorder()
	gw.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/v1/files/content", nil))
	if rec.Body.String() != "exact" {
		t.Fatalf("exact route should win, got %q", rec.Body.String())
	}
}
