//go:build !darwin && !windows

package platform

import "context"

type noopTray struct{}

func NewTray() Tray { return &noopTray{} }

func (t *noopTray) Run(ctx context.Context, _ []byte, _ string, _ TrayCallbacks) error {
	<-ctx.Done()
	return nil
}

func (t *noopTray) Stop() {}
