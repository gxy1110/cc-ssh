import React, { useEffect, useState } from 'react';
import { Activity, Cpu, HardDrive, MemoryStick, Network, Server, AlertCircle } from 'lucide-react';
import { wsUrl } from '../api';
import type { ServerMetrics } from '../types';

interface Props {
  hostId: string | null;
  hostAlias?: string;
}

function formatBytesPerSec(bps: number): string {
  if (bps < 1024) return `${Math.round(bps)} B/s`;
  if (bps < 1024 * 1024) return `${(bps / 1024).toFixed(1)} KB/s`;
  return `${(bps / (1024 * 1024)).toFixed(2)} MB/s`;
}

function formatKB(kb: number): string {
  if (kb < 1024) return `${kb} KB`;
  if (kb < 1024 * 1024) return `${(kb / 1024).toFixed(0)} MB`;
  return `${(kb / (1024 * 1024)).toFixed(1)} GB`;
}

function formatUptime(sec: number): string {
  const days = Math.floor(sec / 86400);
  const hrs = Math.floor((sec % 86400) / 3600);
  const mins = Math.floor((sec % 3600) / 60);
  if (days > 0) return `${days}天 ${hrs}小时`;
  if (hrs > 0) return `${hrs}小时 ${mins}分`;
  return `${mins}分钟`;
}

export const MonitorSidebar: React.FC<Props> = ({ hostId, hostAlias }) => {
  const [metrics, setMetrics] = useState<ServerMetrics | null>(null);
  const [cpuHistory, setCpuHistory] = useState<number[]>([]);
  const [error, setError] = useState('');

  useEffect(() => {
    setMetrics(null);
    setCpuHistory([]);
    setError('');
    if (!hostId) {
      return;
    }

    const ws = new WebSocket(wsUrl(`/api/ws/monitor/${encodeURIComponent(hostId)}`));
    ws.onmessage = (ev) => {
      try {
        const data = JSON.parse(String(ev.data)) as ServerMetrics;
        if (data.error) {
          setError(data.error);
          return;
        }
        setError('');
        setMetrics(data);
        setCpuHistory((prev) => [...prev.slice(-29), data.cpu_percent]);
      } catch {
        // ignore
      }
    };
    ws.onerror = () => setError('监控通道连接中断');

    return () => ws.close();
  }, [hostId]);

  if (!hostId) {
    return (
      <div className="h-full flex flex-col items-center justify-center p-4 text-center text-xs text-slate-500">
        <Activity className="w-6 h-6 mb-2 opacity-40" />
        连接一台服务器后，此处将实时展示 CPU、内存、网络与磁盘状态
      </div>
    );
  }

  const sparkPoints = cpuHistory
    .map((v, i) => {
      const x = cpuHistory.length > 1 ? (i / (cpuHistory.length - 1)) * 220 : 220;
      const y = 36 - (Math.min(100, Math.max(0, v)) / 100) * 32;
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    })
    .join(' ');

  return (
    <div className="h-full overflow-y-auto p-3 space-y-3 text-xs select-none">
      <div className="flex items-center justify-between">
        <div className="flex items-center gap-1.5 font-semibold text-slate-800 dark:text-slate-100 truncate">
          <Server className="w-3.5 h-3.5 text-sky-500 shrink-0" />
          <span className="truncate">{hostAlias || metrics?.host_alias}</span>
        </div>
        <span className="text-[10px] px-1.5 py-0.5 rounded bg-emerald-500/15 text-emerald-500">2s 实时</span>
      </div>

      {error && (
        <div className="flex items-start gap-1.5 rounded-lg bg-rose-500/10 border border-rose-500/25 p-2 text-[11px] text-rose-400">
          <AlertCircle className="w-3.5 h-3.5 shrink-0 mt-0.5" />
          <span className="break-all">{error}</span>
        </div>
      )}

      {!metrics ? (
        <div className="text-[11px] text-slate-500 py-8 text-center">正在采集服务器实时指标...</div>
      ) : (
        <>
          {/* OS & Load */}
          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60 p-2.5 space-y-1">
            <div className="text-[11px] font-medium text-slate-700 dark:text-slate-200 truncate" title={metrics.os}>
              {metrics.os || 'Linux'}
            </div>
            <div className="flex justify-between text-[10px] text-slate-500">
              <span>{metrics.arch} · {metrics.kernel}</span>
            </div>
            <div className="flex justify-between text-[10px] text-slate-500 pt-0.5">
              <span>运行: {formatUptime(metrics.uptime_sec)}</span>
              <span>负载: {metrics.load_1.toFixed(2)} {metrics.load_5.toFixed(2)}</span>
            </div>
          </div>

          {/* CPU + Sparkline */}
          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60 p-2.5 space-y-1.5">
            <div className="flex items-center justify-between">
              <span className="inline-flex items-center gap-1 font-medium text-slate-600 dark:text-slate-300">
                <Cpu className="w-3.5 h-3.5 text-sky-500" /> CPU ({metrics.cpu_cores || '?'} 核)
              </span>
              <span className="font-mono font-semibold text-sky-600 dark:text-sky-400">{metrics.cpu_percent.toFixed(1)}%</span>
            </div>
            <div className="h-1.5 w-full rounded-full bg-slate-200 dark:bg-slate-800 overflow-hidden">
              <div
                className="h-full bg-gradient-to-r from-sky-500 to-cyan-400 transition-all duration-300"
                style={{ width: `${Math.min(100, metrics.cpu_percent)}%` }}
              />
            </div>
            {cpuHistory.length > 1 && (
              <svg viewBox="0 0 220 40" className="w-full h-9 overflow-visible">
                <polyline fill="none" stroke="#38bdf8" strokeWidth="1.6" points={sparkPoints} />
              </svg>
            )}
          </div>

          {/* Memory & Swap */}
          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60 p-2.5 space-y-2">
            <div className="flex items-center justify-between">
              <span className="inline-flex items-center gap-1 font-medium text-slate-600 dark:text-slate-300">
                <MemoryStick className="w-3.5 h-3.5 text-violet-500" /> 内存
              </span>
              <span className="font-mono font-semibold text-violet-500">{metrics.mem_percent.toFixed(1)}%</span>
            </div>
            <div className="h-1.5 w-full rounded-full bg-slate-200 dark:bg-slate-800 overflow-hidden">
              <div
                className="h-full bg-gradient-to-r from-violet-500 to-fuchsia-400 transition-all duration-300"
                style={{ width: `${Math.min(100, metrics.mem_percent)}%` }}
              />
            </div>
            <div className="flex justify-between text-[10px] text-slate-500 font-mono">
              <span>{formatKB(metrics.mem_used_kb)} / {formatKB(metrics.mem_total_kb)}</span>
              {metrics.swap_total_kb > 0 && <span>Swap {formatKB(metrics.swap_used_kb)}</span>}
            </div>
          </div>

          {/* Network Throughput */}
          <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60 p-2.5 space-y-1.5">
            <div className="flex items-center gap-1 font-medium text-slate-600 dark:text-slate-300">
              <Network className="w-3.5 h-3.5 text-emerald-500" /> 实时网络
            </div>
            <div className="grid grid-cols-2 gap-2 font-mono text-[11px]">
              <div className="rounded-lg bg-emerald-500/10 px-2 py-1 text-emerald-600 dark:text-emerald-400">
                ↓ {formatBytesPerSec(metrics.net_rx_bps)}
              </div>
              <div className="rounded-lg bg-amber-500/10 px-2 py-1 text-amber-600 dark:text-amber-400">
                ↑ {formatBytesPerSec(metrics.net_tx_bps)}
              </div>
            </div>
          </div>

          {/* Disks */}
          {metrics.disks.length > 0 && (
            <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60 p-2.5 space-y-2">
              <div className="flex items-center gap-1 font-medium text-slate-600 dark:text-slate-300">
                <HardDrive className="w-3.5 h-3.5 text-amber-500" /> 磁盘分区
              </div>
              {metrics.disks.slice(0, 6).map((d) => (
                <div key={d.mount} className="space-y-0.5">
                  <div className="flex justify-between text-[10px] font-mono">
                    <span className="truncate max-w-[110px] text-slate-700 dark:text-slate-300" title={d.mount}>
                      {d.mount}
                    </span>
                    <span className="text-slate-500">
                      {formatKB(d.used_kb)}/{formatKB(d.total_kb)} ({d.percent}%)
                    </span>
                  </div>
                  <div className="h-1 w-full rounded-full bg-slate-200 dark:bg-slate-800 overflow-hidden">
                    <div
                      className={`h-full ${d.percent > 85 ? 'bg-rose-500' : 'bg-amber-500'}`}
                      style={{ width: `${Math.min(100, d.percent)}%` }}
                    />
                  </div>
                </div>
              ))}
            </div>
          )}

          {/* Top Processes */}
          {metrics.top_processes.length > 0 && (
            <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/60 p-2.5 space-y-1.5">
              <div className="font-medium text-slate-600 dark:text-slate-300">核心进程</div>
              <div className="space-y-1 font-mono text-[10px]">
                {metrics.top_processes.slice(0, 6).map((p) => (
                  <div key={p.pid} className="flex items-center justify-between gap-2 text-slate-600 dark:text-slate-400">
                    <span className="truncate" title={p.command}>
                      {p.command}
                    </span>
                    <span className="shrink-0 text-sky-500">
                      {/^\d+(\.\d+)?$/.test(p.cpu) ? `${p.cpu}%` : p.mem}
                    </span>
                  </div>
                ))}
              </div>
            </div>
          )}
        </>
      )}
    </div>
  );
};
