package platform

import "context"

type TrayCallbacks struct {
	Pair        func()
	OpenStatus  func()
	OpenLogs    func()
	CheckUpdate func()
	Quit        func()
}

type Tray interface {
	// Run blocks on the UI thread until Quit is called or ctx is done.
	Run(ctx context.Context, icon []byte, tooltip string, cb TrayCallbacks) error
	Stop()
}
