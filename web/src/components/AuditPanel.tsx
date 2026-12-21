import React, { useEffect, useState } from 'react';
import { ScrollText, RefreshCw, Bot, User } from 'lucide-react';
import { api } from '../api';
import type { AuditEntry } from '../types';

export const AuditPanel: React.FC = () => {
  const [items, setItems] = useState<AuditEntry[]>([]);
  const [total, setTotal] = useState(0);
  const [actorType, setActorType] = useState('');
  const [hostAlias, setHostAlias] = useState('');
  const [loading, setLoading] = useState(false);
  const [expandedId, setExpandedId] = useState<number | null>(null);

  const load = async () => {
    setLoading(true);
    try {
      const res = await api.listAudit({ limit: 150, actor_type: actorType || undefined, host_alias: hostAlias || undefined });
      setItems(res.items);
      setTotal(res.total);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [actorType]);

  return (
    <div className="h-full overflow-y-auto p-6 max-w-6xl mx-auto space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-lg font-semibold text-slate-900 dark:text-white flex items-center gap-2">
            <ScrollText className="w-5 h-5 text-sky-500" /> 操作审计日志 ({total})
          </h2>
          <p className="text-xs text-slate-500 mt-0.5">完整记录所有 AI MCP 工具调用与人工会话操作（输出内容均已脱敏）</p>
        </div>
        <div className="flex items-center gap-2 text-xs">
          <select
            value={actorType}
            onChange={(e) => setActorType(e.target.value)}
            className="rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1.5 text-slate-800 dark:text-slate-100"
          >
            <option value="">全部来源</option>
            <option value="mcp">仅 AI (MCP)</option>
            <option value="human">仅人工 (WebUI)</option>
          </select>
          <input
            value={hostAlias}
            onChange={(e) => setHostAlias(e.target.value)}
            onKeyDown={(e) => e.key === 'Enter' && void load()}
            placeholder="按主机别名筛选..."
            className="rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-3 py-1.5 text-slate-800 dark:text-slate-100"
          />
          <button
            onClick={() => void load()}
            className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-slate-200 dark:bg-slate-800 hover:bg-slate-300 dark:hover:bg-slate-700 text-slate-800 dark:text-slate-100 cursor-pointer"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} /> 刷新
          </button>
        </div>
      </div>

      <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 overflow-hidden">
        <div className="divide-y divide-slate-200 dark:divide-slate-800 text-xs">
          {items.length === 0 ? (
            <div className="p-8 text-center text-slate-500">暂无审计记录。</div>
          ) : (
            items.map((item) => {
              const expanded = expandedId === item.id;
              return (
                <div
                  key={item.id}
                  onClick={() => setExpandedId(expanded ? null : item.id)}
                  className="p-3.5 hover:bg-slate-50 dark:hover:bg-slate-800/40 cursor-pointer"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2 min-w-0">
                      {item.actor_type === 'mcp' ? (
                        <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded bg-sky-500/15 text-sky-500 font-medium">
                          <Bot className="w-3 h-3" /> {item.actor_name || 'MCP'}
                        </span>
                      ) : (
                        <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded bg-violet-500/15 text-violet-400 font-medium">
                          <User className="w-3 h-3" /> {item.actor_name || 'Human'}
                        </span>
                      )}
                      <span className="font-mono font-semibold text-slate-800 dark:text-slate-100">{item.action}</span>
                      {item.host_alias && (
                        <span className="px-1.5 py-0.5 rounded bg-slate-200 dark:bg-slate-800 font-mono text-[11px] text-slate-700 dark:text-slate-300">
                          @{item.host_alias}
                        </span>
                      )}
                      <span className="font-mono text-slate-500 truncate max-w-md">{item.detail}</span>
                    </div>
                    <div className="flex items-center gap-2 text-[11px] shrink-0">
                      <span
                        className={`px-1.5 py-0.5 rounded ${
                          item.status === 'ok' ? 'bg-emerald-500/15 text-emerald-500' : 'bg-rose-500/15 text-rose-400'
                        }`}
                      >
                        {item.status}
                      </span>
                      <span className="font-mono text-slate-500">{item.duration_ms}ms</span>
                      <span className="text-slate-400">{new Date(item.timestamp * 1000).toLocaleString()}</span>
                    </div>
                  </div>
                  {expanded && item.output_preview && (
                    <pre className="mt-2.5 rounded-lg bg-slate-950 text-slate-300 p-3 font-mono text-[11px] overflow-x-auto whitespace-pre-wrap">
                      {item.output_preview}
                    </pre>
                  )}
                </div>
              );
            })
          )}
        </div>
      </div>
    </div>
  );
};
