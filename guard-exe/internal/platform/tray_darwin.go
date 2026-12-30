//go:build darwin

package platform

/*
#cgo LDFLAGS: -framework Cocoa -framework Foundation
#include <stdlib.h>
void fc_tray_start(const void *data, int len, const char *tip);
void fc_tray_quit(void);
*/
import "C"

import (
	"context"
	_ "embed"
	"runtime"
	"sync"
	"unsafe"
)

//go:embed tray_icon.png
var trayIcon []byte

var (
	trayMu  sync.Mutex
	trayCB  TrayCallbacks
	quitReq func()
)

//export goTrayAction
func goTrayAction(action C.int) {
	trayMu.Lock()
	cb := trayCB
	trayMu.Unlock()
	switch int(action) {
	case 1:
		if cb.OpenStatus != nil {
			cb.OpenStatus()
		}
	case 2:
		if cb.Pair != nil {
			cb.Pair()
		}
	case 3:
		if cb.OpenLogs != nil {
			cb.OpenLogs()
		}
	case 4:
		if cb.CheckUpdate != nil {
			cb.CheckUpdate()
		}
	case 5:
		if cb.Quit != nil {
			cb.Quit()
		}
	}
}

type darwinTray struct{}

func NewTray() Tray { return &darwinTray{} }

func (t *darwinTray) Run(ctx context.Context, icon []byte, tooltip string, cb TrayCallbacks) error {
	if len(icon) == 0 {
		icon = trayIcon
	}
	trayMu.Lock()
	trayCB = cb
	quitReq = func() { _ = ctx.Err() }
	trayMu.Unlock()
	go func() {
		<-ctx.Done()
		t.Stop()
	}()
	runtime.LockOSThread()
	cTip := C.CString(tooltip)
	defer C.free(unsafe.Pointer(cTip))
	var ptr unsafe.Pointer
	if len(icon) > 0 {
		ptr = C.CBytes(icon)
		defer C.free(ptr)
	}
	C.fc_tray_start(ptr, C.int(len(icon)), cTip)
	return nil
}

func (t *darwinTray) Stop() {
	C.fc_tray_quit()
}
