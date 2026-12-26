package monitor

import (
	"context"
	"math"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gxy1110/cc-ssh/core/internal/sshmgr"
)

// DiskMetric summarizes a mounted filesystem.
type DiskMetric struct {
	Filesystem string  `json:"filesystem"`
	Mount      string  `json:"mount"`
	TotalKB    uint64  `json:"total_kb"`
	UsedKB     uint64  `json:"used_kb"`
	AvailKB    uint64  `json:"avail_kb"`
	Percent    float64 `json:"percent"`
}

// NetMetric captures per-interface counters and real-time throughput.
type NetMetric struct {
	Interface string  `json:"interface"`
	RxBytes   uint64  `json:"rx_bytes"`
	TxBytes   uint64  `json:"tx_bytes"`
	RxBps     float64 `json:"rx_bps"`
	TxBps     float64 `json:"tx_bps"`
}

// ProcessMetric captures a top running process.
type ProcessMetric struct {
	PID     string `json:"pid"`
	User    string `json:"user"`
	CPU     string `json:"cpu"`
	Mem     string `json:"mem"`
	Command string `json:"command"`
}

// ServerMetrics is the structured status payload shared by both the WebUI monitor panel
// and the MCP get_server_status tool (strictly using HostAlias, never exposing IP).
type ServerMetrics struct {
	HostAlias     string          `json:"host_alias"`
	OS            string          `json:"os"`
	Kernel        string          `json:"kernel"`
	Arch          string          `json:"arch"`
	UptimeSec     float64         `json:"uptime_sec"`
	Load1         float64         `json:"load_1"`
	Load5         float64         `json:"load_5"`
	Load15        float64         `json:"load_15"`
	CPUPercent    float64         `json:"cpu_percent"`
	CPUCores      int             `json:"cpu_cores"`
	MemTotalKB    uint64          `json:"mem_total_kb"`
	MemUsedKB     uint64          `json:"mem_used_kb"`
	MemPercent    float64         `json:"mem_percent"`
	SwapTotalKB   uint64          `json:"swap_total_kb"`
	SwapUsedKB    uint64          `json:"swap_used_kb"`
	Disks         []DiskMetric    `json:"disks"`
	NetRxBps      float64         `json:"net_rx_bps"`
	NetTxBps      float64         `json:"net_tx_bps"`
	NetInterfaces []NetMetric     `json:"net_interfaces"`
	TopProcesses  []ProcessMetric `json:"top_processes"`
	CollectedAt   int64           `json:"collected_at"`
}

type cpuSample struct {
	total uint64
	idle  uint64
}

type hostSnapshot struct {
	at  time.Time
	cpu cpuSample
	net map[string][2]uint64 // iface -> [rx, tx]
}

// Collector gathers Linux/OpenWrt/BusyBox telemetry over SSH without touching shell history.
type Collector struct {
	mgr  *sshmgr.Manager
	mu   sync.Mutex
	prev map[string]hostSnapshot
}

func NewCollector(mgr *sshmgr.Manager) *Collector {
	return &Collector{
		mgr:  mgr,
		prev: make(map[string]hostSnapshot),
	}
}

// probeScript works on GNU Linux, Alpine, and OpenWrt/iStoreOS (BusyBox).
const probeScript = `
echo "===UNAME==="
uname -srm 2>/dev/null || true
echo "===OS==="
if [ -r /etc/os-release ]; then grep -E '^(PRETTY_NAME|NAME)=' /etc/os-release | head -n2; fi
echo "===UPTIME==="
cat /proc/uptime 2>/dev/null || true
echo "===LOAD==="
cat /proc/loadavg 2>/dev/null || true
echo "===CPU1==="
grep '^cpu' /proc/stat 2>/dev/null || true
echo "===NET1==="
cat /proc/net/dev 2>/dev/null || true
echo "===MEM==="
cat /proc/meminfo 2>/dev/null || true
echo "===DF==="
df -kP 2>/dev/null || df -k 2>/dev/null || true
echo "===PS==="
if ps -eo pid,user,%cpu,%mem,args --sort=-%cpu >/dev/null 2>&1; then
  echo "PS_FMT=GNU"
  ps -eo pid,user,%cpu,%mem,args --sort=-%cpu | head -n 9
else
  echo "PS_FMT=BUSYBOX"
  (ps w 2>/dev/null || ps 2>/dev/null) | grep -v '\[.*\]$' | head -n 12
fi
echo "===NET2==="
cat /proc/net/dev 2>/dev/null || true
echo "===CPU2==="
head -n1 /proc/stat 2>/dev/null || true
echo "===UPTIME2==="
cat /proc/uptime 2>/dev/null || true
`

// Collect fetches and computes a real-time ServerMetrics snapshot for hostID.
func (c *Collector) Collect(ctx context.Context, hostID, hostAlias string) (*ServerMetrics, error) {
	res, err := c.mgr.Exec(ctx, hostID, probeScript, "", 10*time.Second, 128*1024)
	if err != nil {
		return nil, err
	}
	now := time.Now()
	c.mu.Lock()
	prev, hasPrev := c.prev[hostID]
	c.mu.Unlock()

	metrics, nextSnap := parseProbeOutput(hostAlias, res.Stdout, now, prev, hasPrev)

	c.mu.Lock()
	c.prev[hostID] = nextSnap
	c.mu.Unlock()

	return metrics, nil
}

func isVirtualNetIface(iface string) bool {
	if iface == "" || iface == "lo" {
		return true
	}
	virtualPrefixes := []string{
		"veth", "br-", "docker", "virbr", "cni", "flannel", "cali", "kube",
		"dummy", "gre", "gretap", "ip6gre", "ip6tnl", "sit", "siit", "teql",
		"tunl", "erspan", "ifb", "podman", "lxc",
	}
	for _, p := range virtualPrefixes {
		if strings.HasPrefix(iface, p) {
			return true
		}
	}
	return false
}

func isTunnelNetIface(iface string) bool {
	for _, p := range []string{"tun", "utun", "wg", "tailscale", "zt"} {
		if strings.HasPrefix(iface, p) {
			return true
		}
	}
	return false
}

func isFilteredDisk(fs, mount string) bool {
	if mount == "" {
		return true
	}
	// Always keep root mount even when backed by overlayfs:/overlay on OpenWrt/iStoreOS.
	if mount == "/" {
		return false
	}
	// Drop Docker/container overlay mounts and kernel pseudo-filesystems.
	if fs == "overlay" || fs == "efivars" || fs == "none" || fs == "udev" || fs == "devtmpfs" || fs == "squashfs" || fs == "shm" {
		return true
	}
	if strings.HasPrefix(fs, "tmpfs") || strings.HasPrefix(fs, "cgroup") {
		return true
	}
	skipMountSubstrings := []string{
		"/docker/rootfs/",
		"/docker/overlay2/",
		"/var/lib/docker/",
		"/opt/docker",
		"/containerd/",
		"/sys/firmware/",
		"/proc/",
		"/run/",
		"/dev/",
	}
	for _, sub := range skipMountSubstrings {
		if strings.Contains(mount, sub) {
			return true
		}
	}
	if mount == "/rom" || mount == "/overlay" {
		return true
	}
	return false
}

func parseProbeOutput(hostAlias, raw string, now time.Time, prev hostSnapshot, hasPrev bool) (*ServerMetrics, hostSnapshot) {
	sections := splitSections(raw)
	m := &ServerMetrics{
		HostAlias:     hostAlias,
		Disks:         []DiskMetric{},
		NetInterfaces: []NetMetric{},
		TopProcesses:  []ProcessMetric{},
		CollectedAt:   now.Unix(),
	}

	// UNAME
	if parts := strings.Fields(sections["UNAME"]); len(parts) >= 3 {
		m.OS = parts[0]
		m.Kernel = parts[1]
		m.Arch = parts[2]
	}
	// OS pretty name
	for _, line := range strings.Split(sections["OS"], "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "PRETTY_NAME=") {
			m.OS = strings.Trim(strings.TrimPrefix(line, "PRETTY_NAME="), `"`)
			break
		}
		if strings.HasPrefix(line, "NAME=") && m.OS == "" {
			m.OS = strings.Trim(strings.TrimPrefix(line, "NAME="), `"`)
		}
	}

	// UPTIME
	if fields := strings.Fields(sections["UPTIME"]); len(fields) >= 1 {
		m.UptimeSec, _ = strconv.ParseFloat(fields[0], 64)
	}

	// LOAD
	if fields := strings.Fields(sections["LOAD"]); len(fields) >= 3 {
		m.Load1, _ = strconv.ParseFloat(fields[0], 64)
		m.Load5, _ = strconv.ParseFloat(fields[1], 64)
		m.Load15, _ = strconv.ParseFloat(fields[2], 64)
	}

	// CPU
	var cpu1, cpu2 cpuSample
	cores := 0
	for _, line := range strings.Split(sections["CPU1"], "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "cpu ") {
			cpu1 = parseCPULine(line)
		} else if strings.HasPrefix(line, "cpu") {
			cores++
		}
	}
	if cores > 0 {
		m.CPUCores = cores
	}
	for _, line := range strings.Split(sections["CPU2"], "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "cpu ") {
			cpu2 = parseCPULine(line)
			break
		}
	}
	if hasPrev && now.Sub(prev.at) <= 60*time.Second && cpu2.total > prev.cpu.total {
		m.CPUPercent = calcCPUPercent(prev.cpu, cpu2)
	} else if cpu2.total > cpu1.total {
		m.CPUPercent = calcCPUPercent(cpu1, cpu2)
	}

	// MEM
	memMap := make(map[string]uint64)
	for _, line := range strings.Split(sections["MEM"], "\n") {
		parts := strings.Fields(line)
		if len(parts) >= 2 {
			k := strings.TrimSuffix(parts[0], ":")
			val, _ := strconv.ParseUint(parts[1], 10, 64)
			memMap[k] = val
		}
	}
	m.MemTotalKB = memMap["MemTotal"]
	avail := memMap["MemAvailable"]
	if avail == 0 {
		avail = memMap["MemFree"] + memMap["Buffers"] + memMap["Cached"]
	}
	if m.MemTotalKB >= avail {
		m.MemUsedKB = m.MemTotalKB - avail
	}
	if m.MemTotalKB > 0 {
		m.MemPercent = round1(float64(m.MemUsedKB) * 100 / float64(m.MemTotalKB))
	}
	m.SwapTotalKB = memMap["SwapTotal"]
	if m.SwapTotalKB >= memMap["SwapFree"] {
		m.SwapUsedKB = m.SwapTotalKB - memMap["SwapFree"]
	}

	// NET (filter out Docker/virtual bridges to prevent double counting)
	net1Map := parseNetDev(sections["NET1"])
	netEndSection := sections["NET2"]
	if netEndSection == "" {
		netEndSection = sections["NET"]
	}
	curNet := parseNetDev(netEndSection)

	var uptime2 float64
	if fields := strings.Fields(sections["UPTIME2"]); len(fields) >= 1 {
		uptime2, _ = strconv.ParseFloat(fields[0], 64)
	}

	dt := now.Sub(prev.at).Seconds()
	baseNet := prev.net
	useNetDelta := hasPrev && dt > 0.1 && dt <= 60
	if !useNetDelta && len(net1Map) > 0 && uptime2 > m.UptimeSec {
		inlineDt := uptime2 - m.UptimeSec
		if inlineDt >= 0.02 {
			dt = inlineDt
			baseNet = net1Map
			useNetDelta = true
		}
	}

	var physRx, physTx, fallbackRx, fallbackTx float64
	hasPhys := false

	for iface, pair := range curNet {
		rx, tx := pair[0], pair[1]
		nm := NetMetric{
			Interface: iface,
			RxBytes:   rx,
			TxBytes:   tx,
		}
		if useNetDelta {
			if old, ok := baseNet[iface]; ok {
				if rx >= old[0] {
					nm.RxBps = math.Round(float64(rx-old[0]) / dt)
				}
				if tx >= old[1] {
					nm.TxBps = math.Round(float64(tx-old[1]) / dt)
				}
			}
		}
		if !isTunnelNetIface(iface) {
			hasPhys = true
			physRx += nm.RxBps
			physTx += nm.TxBps
		} else {
			fallbackRx += nm.RxBps
			fallbackTx += nm.TxBps
		}
		m.NetInterfaces = append(m.NetInterfaces, nm)
	}
	if hasPhys {
		m.NetRxBps = physRx
		m.NetTxBps = physTx
	} else {
		m.NetRxBps = fallbackRx
		m.NetTxBps = fallbackTx
	}
	sort.Slice(m.NetInterfaces, func(i, j int) bool {
		return m.NetInterfaces[i].Interface < m.NetInterfaces[j].Interface
	})

	// DF (filter Docker overlay layers & pseudo-filesystems)
	seenMount := make(map[string]bool)
	for i, line := range strings.Split(sections["DF"], "\n") {
		if i == 0 {
			continue
		}
		fields := strings.Fields(line)
		if len(fields) < 6 {
			continue
		}
		fs := fields[0]
		mount := fields[5]
		if isFilteredDisk(fs, mount) || seenMount[mount] {
			continue
		}
		seenMount[mount] = true
		total, _ := strconv.ParseUint(fields[1], 10, 64)
		used, _ := strconv.ParseUint(fields[2], 10, 64)
		availKB, _ := strconv.ParseUint(fields[3], 10, 64)
		if total == 0 {
			continue
		}
		pct := round1(float64(used) * 100 / float64(total))
		m.Disks = append(m.Disks, DiskMetric{
			Filesystem: fs,
			Mount:      mount,
			TotalKB:    total,
			UsedKB:     used,
			AvailKB:    availKB,
			Percent:    pct,
		})
	}
	sort.Slice(m.Disks, func(i, j int) bool {
		if m.Disks[i].Mount == "/" {
			return true
		}
		if m.Disks[j].Mount == "/" {
			return false
		}
		return m.Disks[i].Mount < m.Disks[j].Mount
	})

	// PS (supports both GNU ps and BusyBox/OpenWrt ps w)
	psFmt := "GNU"
	psLines := strings.Split(sections["PS"], "\n")
	headerSkipped := false
	for _, rawLine := range psLines {
		line := strings.TrimSpace(rawLine)
		if line == "" {
			continue
		}
		if line == "PS_FMT=GNU" {
			psFmt = "GNU"
			continue
		}
		if line == "PS_FMT=BUSYBOX" {
			psFmt = "BUSYBOX"
			continue
		}
		fields := strings.Fields(line)
		if !headerSkipped && len(fields) > 0 && strings.EqualFold(fields[0], "PID") {
			headerSkipped = true
			continue
		}
		if len(fields) < 5 {
			continue
		}
		cmd := strings.Join(fields[4:], " ")
		if strings.HasPrefix(cmd, "[") && strings.HasSuffix(cmd, "]") {
			continue
		}
		if len(cmd) > 96 {
			cmd = cmd[:96] + "..."
		}
		if psFmt == "BUSYBOX" {
			// BusyBox ps w format: PID USER VSZ STAT COMMAND...
			vszLabel := formatBusyBoxVSZ(fields[2])
			m.TopProcesses = append(m.TopProcesses, ProcessMetric{
				PID:     fields[0],
				User:    fields[1],
				CPU:     fields[3], // STAT (e.g. S, R)
				Mem:     vszLabel,
				Command: cmd,
			})
		} else {
			m.TopProcesses = append(m.TopProcesses, ProcessMetric{
				PID:     fields[0],
				User:    fields[1],
				CPU:     fields[2],
				Mem:     fields[3],
				Command: cmd,
			})
		}
		if len(m.TopProcesses) >= 8 {
			break
		}
	}

	finalCPU := cpu2
	if finalCPU.total == 0 {
		finalCPU = cpu1
	}
	return m, hostSnapshot{
		at:  now,
		cpu: finalCPU,
		net: curNet,
	}
}

func formatBusyBoxVSZ(raw string) string {
	// BusyBox VSZ may be numeric KB (e.g. "45120") or already suffixed (e.g. "45m").
	kb, err := strconv.ParseUint(raw, 10, 64)
	if err != nil {
		return raw
	}
	if kb >= 1024*1024 {
		return strconv.FormatFloat(float64(kb)/(1024*1024), 'f', 1, 64) + "G"
	}
	if kb >= 1024 {
		return strconv.FormatUint(kb/1024, 10) + "M"
	}
	return raw + "K"
}

func splitSections(raw string) map[string]string {
	res := make(map[string]string)
	var curKey string
	var buf []string
	flush := func() {
		if curKey != "" {
			res[curKey] = strings.TrimSpace(strings.Join(buf, "\n"))
		}
	}
	for _, line := range strings.Split(strings.ReplaceAll(raw, "\r\n", "\n"), "\n") {
		trimmed := strings.TrimSpace(line)
		if strings.HasPrefix(trimmed, "===") && strings.HasSuffix(trimmed, "===") && len(trimmed) > 6 {
			flush()
			curKey = strings.TrimSuffix(strings.TrimPrefix(trimmed, "==="), "===")
			buf = nil
			continue
		}
		buf = append(buf, line)
	}
	flush()
	return res
}

func parseNetDev(section string) map[string][2]uint64 {
	res := make(map[string][2]uint64)
	if section == "" {
		return res
	}
	for _, line := range strings.Split(section, "\n") {
		colon := strings.Index(line, ":")
		if colon <= 0 {
			continue
		}
		iface := strings.TrimSpace(line[:colon])
		if isVirtualNetIface(iface) {
			continue
		}
		fields := strings.Fields(line[colon+1:])
		if len(fields) < 9 {
			continue
		}
		rx, _ := strconv.ParseUint(fields[0], 10, 64)
		tx, _ := strconv.ParseUint(fields[8], 10, 64)
		res[iface] = [2]uint64{rx, tx}
	}
	return res
}

func parseCPULine(line string) cpuSample {
	fields := strings.Fields(line)
	if len(fields) < 5 {
		return cpuSample{}
	}
	var total, idle uint64
	for i := 1; i < len(fields); i++ {
		v, _ := strconv.ParseUint(fields[i], 10, 64)
		total += v
		if i == 4 || i == 5 { // idle + iowait
			idle += v
		}
	}
	return cpuSample{total: total, idle: idle}
}

func calcCPUPercent(a, b cpuSample) float64 {
	dt := float64(b.total - a.total)
	if dt <= 0 {
		return 0
	}
	di := float64(b.idle - a.idle)
	pct := (1.0 - di/dt) * 100.0
	if pct < 0 {
		pct = 0
	}
	if pct > 100 {
		pct = 100
	}
	return round1(pct)
}

func round1(v float64) float64 {
	return math.Round(v*10) / 10
}
