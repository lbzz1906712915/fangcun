//go:build !darwin

package platform

import "context"

// NewTray is a no-op placeholder on non-darwin platforms until the Win32 tray
// is ported into this package.
type noopTray struct{}

func NewTray() Tray { return &noopTray{} }

func (t *noopTray) Run(ctx context.Context, _ []byte, _ string, _ TrayCallbacks) error {
	<-ctx.Done()
	return nil
}

func (t *noopTray) Stop() {}
