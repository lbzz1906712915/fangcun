// Package db 是方寸自己的 PostgreSQL 连接、库角色自举与迁移。
//
// 与河图完全分开：方寸用独立的 fangcun 库和 fangcun 角色，不碰 hetu 库，
// 也不共用角色；河图照旧连它自己的库。库与角色首次使用时由本包代建，
// 之后按 migrations/ 里的文件顺序补齐，迁移记录落在 core.schema_migrations。
package db

import (
	"context"
	"embed"
	"fmt"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"fangcun-guard/internal/kernel"
)

//go:embed migrations/*.sql
var migrationsFS embed.FS

// retryGap 是连不上数据库时的重试间隔：PostgreSQL 由守护托管，可能比后端晚起来，
// 每次请求都去连一遍会把启动期的日志刷满。
const retryGap = 5 * time.Second

type Config struct {
	// DSN 给了就直连，不再代建库与角色（外部托管的库用这条）。
	DSN      string
	AdminDSN string
	Name     string
	User     string
	Host     string
	Port     int
}

func env(keys ...string) string {
	for _, k := range keys {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	return ""
}

func configFromEnv() Config {
	port := 5432
	if v := env("FANGCUN_DB_PORT"); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			port = n
		}
	}
	return Config{
		DSN:      env("FANGCUN_DB_DSN"),
		AdminDSN: env("FANGCUN_DB_ADMIN_DSN"),
		Name:     orDefault(env("FANGCUN_DB_NAME"), "fangcun"),
		User:     orDefault(env("FANGCUN_DB_USER"), "fangcun"),
		Host:     orDefault(env("FANGCUN_DB_HOST"), "127.0.0.1"),
		Port:     port,
	}
}

func orDefault(v, def string) string {
	if v == "" {
		return def
	}
	return v
}

func (c Config) appDSN() string {
	if c.DSN != "" {
		return c.DSN
	}
	return fmt.Sprintf("postgres://%s@%s:%d/%s?sslmode=disable", c.User, c.Host, c.Port, c.Name)
}

func (c Config) adminDSN() string {
	if c.AdminDSN != "" {
		return c.AdminDSN
	}
	return fmt.Sprintf("postgres://postgres@%s:%d/postgres?sslmode=disable", c.Host, c.Port)
}

type Service struct {
	logger  *kernel.Logger
	cfg     Config
	mu      sync.Mutex
	pool    *pgxpool.Pool
	lastErr error
	lastTry time.Time
}

func New(logger *kernel.Logger) *Service {
	return &Service{logger: logger, cfg: configFromEnv()}
}

// Pool 首次调用时自举库与角色并跑完迁移；数据库没起来时返回错误，冷却过后再试。
func (s *Service) Pool(ctx context.Context) (*pgxpool.Pool, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.pool != nil {
		return s.pool, nil
	}
	if s.lastErr != nil && time.Since(s.lastTry) < retryGap {
		return nil, s.lastErr
	}
	s.lastTry = time.Now()
	if err := s.ensureDatabase(ctx); err != nil {
		s.lastErr = err
		return nil, err
	}
	pool, err := pgxpool.New(ctx, s.cfg.appDSN())
	if err != nil {
		s.lastErr = err
		return nil, err
	}
	if err := s.migrate(ctx, pool); err != nil {
		pool.Close()
		s.lastErr = err
		return nil, err
	}
	s.pool = pool
	s.lastErr = nil
	s.logger.Printf("数据库就绪：%s", s.cfg.appDSN())
	return pool, nil
}

// ensureDatabase 用本机超级用户建方寸自己的角色与库；已存在就跳过。
func (s *Service) ensureDatabase(ctx context.Context) error {
	if s.cfg.DSN != "" {
		return nil
	}
	admin, err := pgx.Connect(ctx, s.cfg.adminDSN())
	if err != nil {
		return fmt.Errorf("连不上 PostgreSQL：%w", err)
	}
	defer admin.Close(ctx)
	var hasRole bool
	if err := admin.QueryRow(ctx, "select exists(select 1 from pg_roles where rolname=$1)", s.cfg.User).Scan(&hasRole); err != nil {
		return err
	}
	if !hasRole {
		if _, err := admin.Exec(ctx, "create role "+pgx.Identifier{s.cfg.User}.Sanitize()+" login"); err != nil {
			return fmt.Errorf("建角色 %s 失败：%w", s.cfg.User, err)
		}
	}
	var hasDB bool
	if err := admin.QueryRow(ctx, "select exists(select 1 from pg_database where datname=$1)", s.cfg.Name).Scan(&hasDB); err != nil {
		return err
	}
	if !hasDB {
		sql := "create database " + pgx.Identifier{s.cfg.Name}.Sanitize() + " owner " + pgx.Identifier{s.cfg.User}.Sanitize()
		if _, err := admin.Exec(ctx, sql); err != nil {
			return fmt.Errorf("建库 %s 失败：%w", s.cfg.Name, err)
		}
		s.logger.Printf("已建库 %s（属主 %s）", s.cfg.Name, s.cfg.User)
	}
	return nil
}

func (s *Service) migrate(ctx context.Context, pool *pgxpool.Pool) error {
	if _, err := pool.Exec(ctx, `create schema if not exists core;
create table if not exists core.schema_migrations(version text primary key, applied_at timestamptz not null default now())`); err != nil {
		return err
	}
	names, err := migrationNames()
	if err != nil {
		return err
	}
	for _, name := range names {
		var applied bool
		if err := pool.QueryRow(ctx, "select exists(select 1 from core.schema_migrations where version=$1)", name).Scan(&applied); err != nil {
			return err
		}
		if applied {
			continue
		}
		body, err := migrationsFS.ReadFile("migrations/" + name)
		if err != nil {
			return err
		}
		tx, err := pool.Begin(ctx)
		if err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, string(body)); err != nil {
			_ = tx.Rollback(ctx)
			return fmt.Errorf("迁移 %s 失败：%w", name, err)
		}
		if _, err := tx.Exec(ctx, "insert into core.schema_migrations(version) values ($1)", name); err != nil {
			_ = tx.Rollback(ctx)
			return err
		}
		if err := tx.Commit(ctx); err != nil {
			return err
		}
		s.logger.Printf("已应用迁移 %s", name)
	}
	return nil
}

func migrationNames() ([]string, error) {
	entries, err := migrationsFS.ReadDir("migrations")
	if err != nil {
		return nil, err
	}
	names := make([]string, 0, len(entries))
	for _, e := range entries {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".sql") {
			names = append(names, e.Name())
		}
	}
	sort.Strings(names)
	return names, nil
}
