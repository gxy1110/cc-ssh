package monitor

import (
	"testing"
	"time"
)

func TestParseProbeOutputAndDeltas(t *testing.T) {
	raw1 := `
===UNAME===
Linux 6.6.15 aarch64
===OS===
PRETTY_NAME="iStoreOS 22.03.6"
===UPTIME===
86400.50 172000.00
===LOAD===
0.25 0.30 0.28 1/120 1234
===CPU1===
cpu  1000 0 500 8500 0 0 0 0
cpu0 500 0 250 4250 0 0 0 0
cpu1 500 0 250 4250 0 0 0 0
===MEM===
MemTotal:        4096000 kB
MemFree:         1000000 kB
MemAvailable:    2048000 kB
SwapTotal:       1024000 kB
SwapFree:         512000 kB
===NET===
Inter-|   Receive
  lo: 100 1 0 0 0 0 0 0 100 1 0 0 0 0 0 0
eth0: 10000 10 0 0 0 0 0 0 20000 10 0 0 0 0 0 0
===DF===
Filesystem 1024-blocks Used Available Capacity Mounted on
/dev/sda1 1000000 400000 600000 40% /
tmpfs 500000 100 499900 1% /tmp
===PS===
PID USER %CPU %MEM COMMAND
123 root 4.2 1.5 dockerd
===CPU2===
cpu  1010 0 510 8580 0 0 0 0
`
	t1 := time.Now()
	m1, snap1 := parseProbeOutput("istoreos-home", raw1, t1, hostSnapshot{}, false)
	if m1.OS != "iStoreOS 22.03.6" || m1.CPUCores != 2 || m1.MemPercent != 50.0 {
		t.Fatalf("unexpected m1: %+v", m1)
	}
	if len(m1.Disks) != 1 || m1.Disks[0].Mount != "/" {
		t.Fatalf("expected tmpfs filtered and / retained: %+v", m1.Disks)
	}
	if m1.CPUPercent != 20.0 {
		t.Fatalf("expected 20.0%% CPU from cpu1->cpu2 delta, got %v", m1.CPUPercent)
	}

	raw2 := `
===UNAME===
Linux 6.6.15 aarch64
===OS===
PRETTY_NAME="iStoreOS 22.03.6"
===UPTIME===
86402.50 172000.00
===LOAD===
0.25 0.30 0.28 1/120 1234
===CPU1===
cpu  1010 0 510 8580 0 0 0 0
===MEM===
MemTotal:        4096000 kB
MemAvailable:    2048000 kB
===NET===
eth0: 30000 20 0 0 0 0 0 0 50000 20 0 0 0 0 0 0
===DF===
Filesystem 1024-blocks Used Available Capacity Mounted on
/dev/sda1 1000000 400000 600000 40% /
===PS===
PID USER %CPU %MEM COMMAND
===CPU2===
cpu  1060 0 560 8680 0 0 0 0
`
	m2, _ := parseProbeOutput("istoreos-home", raw2, t1.Add(2*time.Second), snap1, true)
	if m2.NetRxBps != 10000 || m2.NetTxBps != 15000 {
		t.Fatalf("expected rx=10000 tx=15000 bps, got rx=%v tx=%v", m2.NetRxBps, m2.NetTxBps)
	}
	if m2.CPUPercent != 50.0 {
		t.Fatalf("expected 50.0%% CPU delta, got %v", m2.CPUPercent)
	}
}
