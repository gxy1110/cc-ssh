package monitor

import (
	"testing"
	"time"
)

func TestParseProbeOutputFiltersDockerAndParsesBusyBoxPS(t *testing.T) {
	raw1 := `
===UNAME===
Linux 6.12.112 x86_64
===OS===
PRETTY_NAME="iStoreOS 25.12.6"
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
br-lan: 10000 10 0 0 0 0 0 0 20000 10 0 0 0 0 0 0
veth1234: 5000 5 0 0 0 0 0 0 5000 5 0 0 0 0 0 0
docker0: 100 1 0 0 0 0 0 0 100 1 0 0 0 0 0 0
===DF===
Filesystem 1024-blocks Used Available Capacity Mounted on
/dev/root 218368 218368 0 100% /rom
overlayfs:/overlay 122605136 13138500 109446156 11% /
/dev/sda3 122605136 13138500 109446156 11% /overlay
/dev/sda1 130798 8604 122194 7% /boot
overlay 122605136 13138500 109446156 11% /overlay/upper/opt/docker/rootfs/overlayfs/abc123
tmpfs 500000 100 499900 1% /tmp
===PS===
PS_FMT=BUSYBOX
  PID USER       VSZ STAT COMMAND
    1 root      1420 S    /sbin/procd
  670 root    245760 S    /usr/bin/dockerd
===CPU2===
cpu  1010 0 510 8580 0 0 0 0
`
	t1 := time.Now()
	m1, snap1 := parseProbeOutput("istore-os", raw1, t1, hostSnapshot{}, false)
	if m1.OS != "iStoreOS 25.12.6" || m1.CPUCores != 2 || m1.MemPercent != 50.0 {
		t.Fatalf("unexpected m1: %+v", m1)
	}
	if len(m1.Disks) != 2 || m1.Disks[0].Mount != "/" || m1.Disks[1].Mount != "/boot" {
		t.Fatalf("expected only / and /boot disks after filtering docker/overlay/rom, got: %+v", m1.Disks)
	}
	if len(m1.NetInterfaces) != 1 || m1.NetInterfaces[0].Interface != "eth0" {
		t.Fatalf("expected only eth0 after filtering br-lan/veth/docker0/lo, got: %+v", m1.NetInterfaces)
	}
	if len(m1.TopProcesses) != 2 || m1.TopProcesses[1].Command != "/usr/bin/dockerd" || m1.TopProcesses[1].Mem != "240M" {
		t.Fatalf("expected BusyBox ps parsed cleanly, got: %+v", m1.TopProcesses)
	}
	if m1.CPUPercent != 20.0 {
		t.Fatalf("expected 20.0%% CPU from cpu1->cpu2 delta, got %v", m1.CPUPercent)
	}

	raw2 := `
===UNAME===
Linux 6.12.112 x86_64
===OS===
PRETTY_NAME="iStoreOS 25.12.6"
===MEM===
MemTotal:        4096000 kB
MemAvailable:    2048000 kB
===NET===
eth0: 30000 20 0 0 0 0 0 0 50000 20 0 0 0 0 0 0
br-lan: 30000 20 0 0 0 0 0 0 50000 20 0 0 0 0 0 0
===DF===
Filesystem 1024-blocks Used Available Capacity Mounted on
overlayfs:/overlay 122605136 13138500 109446156 11% /
===PS===
PS_FMT=GNU
PID USER %CPU %MEM COMMAND
123 root 4.2 1.5 dockerd
===CPU2===
cpu  1060 0 560 8680 0 0 0 0
`
	m2, _ := parseProbeOutput("istore-os", raw2, t1.Add(2*time.Second), snap1, true)
	if m2.NetRxBps != 10000 || m2.NetTxBps != 15000 {
		t.Fatalf("expected rx=10000 tx=15000 bps without double counting, got rx=%v tx=%v", m2.NetRxBps, m2.NetTxBps)
	}
	if m2.CPUPercent != 50.0 {
		t.Fatalf("expected 50.0%% CPU delta, got %v", m2.CPUPercent)
	}
	if len(m2.TopProcesses) != 1 || m2.TopProcesses[0].CPU != "4.2" {
		t.Fatalf("expected GNU ps parsed, got %+v", m2.TopProcesses)
	}
}

func TestFirstProbeComputesInlineNetDelta(t *testing.T) {
	raw := `
===UPTIME===
100.00 200.00
===NET1===
eth0: 10000 10 0 0 0 0 0 0 20000 10 0 0 0 0 0 0
===NET2===
eth0: 15000 15 0 0 0 0 0 0 22500 12 0 0 0 0 0 0
===UPTIME2===
100.50 201.00
`
	m, _ := parseProbeOutput("node1", raw, time.Now(), hostSnapshot{}, false)
	if m.NetRxBps != 10000 || m.NetTxBps != 5000 {
		t.Fatalf("expected inline first-probe net delta rx=10000 tx=5000, got rx=%v tx=%v", m.NetRxBps, m.NetTxBps)
	}
}
