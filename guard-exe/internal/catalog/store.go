package catalog

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"sync"

	"fangcun-guard/internal/kernel"
)

// Document is the on-disk shape of every catalog, so schema upgrades are
// always explicit and testable.
type Document[T any] struct {
	SchemaVersion int `json:"schemaVersion"`
	Items         []T `json:"items"`
}

// File is a user-maintainable, atomically persisted list. Seed items are only
// written when the file does not exist; upgrades never overwrite user edits.
type File[T any] struct {
	mu       sync.RWMutex
	path     string
	idOf     func(T) string
	validate func(T) error
	items    []T
}

func Open[T any](path string, schemaVersion int, seed []T,
	idOf func(T) string, validate func(T) error) (*File[T], error) {
	f := &File[T]{path: path, idOf: idOf, validate: validate}
	raw, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		f.items = append([]T(nil), seed...)
		if err := f.saveLocked(); err != nil {
			return nil, err
		}
		return f, nil
	}
	if err != nil {
		return nil, err
	}
	var doc Document[T]
	if err := json.Unmarshal(raw, &doc); err != nil {
		return nil, fmt.Errorf("解析目录 %s 失败: %w", path, err)
	}
	for _, it := range doc.Items {
		if err := validate(it); err != nil {
			return nil, fmt.Errorf("目录 %s 中存在非法条目: %w", path, err)
		}
	}
	f.items = doc.Items
	return f, nil
}

func (f *File[T]) List() []T {
	f.mu.RLock()
	defer f.mu.RUnlock()
	return append([]T(nil), f.items...)
}

func (f *File[T]) Get(id string) (T, bool) {
	f.mu.RLock()
	defer f.mu.RUnlock()
	for _, it := range f.items {
		if f.idOf(it) == id {
			return it, true
		}
	}
	var zero T
	return zero, false
}

func (f *File[T]) Upsert(item T) error {
	if err := f.validate(item); err != nil {
		return err
	}
	id := f.idOf(item)
	if id == "" {
		return errors.New("条目缺少 id")
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	for i := range f.items {
		if f.idOf(f.items[i]) == id {
			f.items[i] = item
			return f.saveLocked()
		}
	}
	f.items = append(f.items, item)
	return f.saveLocked()
}

func (f *File[T]) Delete(id string) (bool, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	for i := range f.items {
		if f.idOf(f.items[i]) == id {
			f.items = append(f.items[:i], f.items[i+1:]...)
			return true, f.saveLocked()
		}
	}
	return false, nil
}

func (f *File[T]) Replace(items []T) error {
	for _, it := range items {
		if err := f.validate(it); err != nil {
			return err
		}
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	f.items = append([]T(nil), items...)
	return f.saveLocked()
}

func (f *File[T]) saveLocked() error {
	doc := Document[T]{SchemaVersion: 1, Items: append([]T(nil), f.items...)}
	return kernel.WriteJSONAtomic(f.path, doc, 0o600)
}
