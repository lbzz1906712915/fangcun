package schedule

import (
	"os/exec"
)

// kept in a separate file so tests can replace it if needed.
var execCommand = exec.CommandContext
