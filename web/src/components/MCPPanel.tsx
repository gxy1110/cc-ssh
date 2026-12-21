import React, { useEffect, useState } from 'react';
import { Bot, KeyRound, Plus, Copy, Check, Ban, Trash2, Eye, ShieldCheck, AlertTriangle } from 'lucide-react';
import { api } from '../api';
import { copyToClipboard } from '../utils/clipboard';
import type { HostPublic, MCPToken, SessionInfo } from '../types';

interface Props {
  hosts: HostPublic[];
  aiSessions: SessionInfo[];
  onWatchSession: (sess: SessionInfo) => void;
}

export const MCPPanel: React.FC<Props> = ({ hosts, aiSessions, onWatchSession }) => {
  const [tokens, setTokens] = useState<MCPToken[]>([]);
  const [allTools, setAllTools] = useState<string[]>([]);
  const [showCreate, setShowCreate] = useState(false);

  const [name, setName] = useState('');
  const [selectedAliases, setSelectedAliases] = useState<string[]>([]);
  const [tagsText, setTagsText] = useState('');
  const [selectedTools, setSelectedTools] = useState<string[]>([]);
  const [expiresInDays, setExpiresInDays] = useState(0);

  const [newRawToken, setNewRawToken] = useState('');
  const [previewToken, setPreviewToken] = useState('');
  const [copiedKey, setCopiedKey] = useState('');
  const [copyError, setCopyError] = useState('');

  const load = async () => {
    const [tRes, tlRes] = await Promise.all([api.listTokens(), api.listMCPTools()]);
    setTokens(tRes.tokens);
    setAllTools(tlRes.tools);
  };

  useEffect(() => {
    void load();
  }, []);

  const handleCopy = async (key: string, text: string) => {
    setCopyError('');
    const ok = await copyToClipboard(text);
    if (ok) {
      setCopiedKey(key);
      setTimeout(() => setCopiedKey((cur) => (cur === key ? '' : cur)), 2000);
    } else {
      setCopyError('浏览器阻止了剪贴板访问，请手动全选下方代码块复制');
    }
  };

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    const res = await api.createToken({
      name: name.trim(),
      allowed_aliases: selectedAliases,
      allowed_tags: tagsText
        .split(/[,，]/)
        .map((s) => s.trim())
        .filter(Boolean),
      allowed_tools: selectedTools,
      expires_in_days: Number(expiresInDays) || 0,
    });
    setNewRawToken(res.raw_token);
    setPreviewToken(res.raw_token);
    setShowCreate(false);
    setName('');
    setSelectedAliases([]);
    setTagsText('');
    setSelectedTools([]);
    setExpiresInDays(0);
    await load();
  };

  const endpointUrl = `${window.location.origin}/mcp`;
  const activeTokenValue = previewToken.trim() || newRawToken.trim() || 'ccssh_YOUR_TOKEN_HERE';
  const usingPlaceholder = activeTokenValue === 'ccssh_YOUR_TOKEN_HERE';

  const httpConfig = JSON.stringify(
    {
      mcpServers: {
        'cc-ssh': {
          url: endpointUrl,
          headers: {
            Authorization: `Bearer ${activeTokenValue}`,
          },
        },
      },
    },
    null,
    2,
  );

  const bridgeConfig = JSON.stringify(
    {
      mcpServers: {
        'cc-ssh': {
          command: 'cc-ssh',
          args: ['mcp', 'bridge', '--url', endpointUrl],
          env: {
            CC_SSH_MCP_TOKEN: activeTokenValue,
          },
        },
      },
    },
    null,
    2,
  );

  const aiHosts = hosts.filter((h) => h.ai_enabled);

  return (
    <div className="h-full overflow-y-auto p-6 max-w-5xl mx-auto space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-lg font-semibold text-slate-900 dark:text-white flex items-center gap-2">
            <Bot className="w-5 h-5 text-sky-500" /> MCP 智能体网关 & Token 授权中心
          </h2>
          <p className="text-xs text-slate-500 mt-0.5">
            严格别名隔离：智能体仅可见开启「允许 AI 访问」的主机别名、标签与备注，绝不暴露 IP、端口、账号、密码或私钥。
          </p>
        </div>
        <button
          onClick={() => setShowCreate((v) => !v)}
          className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold text-xs cursor-pointer"
        >
          <Plus className="w-4 h-4" /> 签发 Agent Token
        </button>
      </div>

      {/* Live AI Sessions Watch */}
      <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 space-y-3">
        <div className="flex items-center justify-between">
          <h3 className="text-sm font-semibold text-slate-900 dark:text-white">实时 AI 交互式终端会话 ({aiSessions.length})</h3>
          <span className="text-[11px] text-slate-500">点击「围观/接管」即可进入实时画面，随时锁定 AI 写入并接管键盘</span>
        </div>
        {aiSessions.length === 0 ? (
          <div className="text-xs text-slate-500 py-3">当前没有运行中的 AI PTY 会话。</div>
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-2.5">
            {aiSessions.map((s) => (
              <div
                key={s.id}
                className="flex items-center justify-between gap-3 rounded-xl border border-sky-500/30 bg-sky-500/5 px-3.5 py-2.5"
              >
                <div className="min-w-0">
                  <div className="text-xs font-semibold text-slate-900 dark:text-white truncate">
                    {s.host_alias} · <span className="text-sky-500">{s.owner_name}</span>
                  </div>
                  <div className="text-[11px] text-slate-500">
                    {s.taken_over_by ? `已由 ${s.taken_over_by} 接管` : 'AI 正在控制中'} · {s.id}
                  </div>
                </div>
                <button
                  onClick={() => onWatchSession(s)}
                  className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold text-xs shrink-0 cursor-pointer"
                >
                  <Eye className="w-3.5 h-3.5" /> 围观 / 接管
                </button>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Newly Minted Token Banner */}
      {newRawToken && (
        <div className="rounded-2xl border border-emerald-500/40 bg-emerald-500/10 p-4 space-y-2">
          <div className="flex items-center gap-2 text-xs font-semibold text-emerald-600 dark:text-emerald-300">
            <ShieldCheck className="w-4 h-4" /> Token 已签发（明文仅展示这一次，且已自动填入下方配置模板）
          </div>
          <div className="flex items-center gap-2">
            <code className="flex-1 rounded-lg bg-slate-950 text-emerald-300 px-3 py-2 font-mono text-xs break-all">
              {newRawToken}
            </code>
            <button
              onClick={() => void handleCopy('raw', newRawToken)}
              className="inline-flex items-center gap-1 px-3 py-2 rounded-lg bg-emerald-500 hover:bg-emerald-400 text-slate-950 font-semibold text-xs cursor-pointer shrink-0"
            >
              {copiedKey === 'raw' ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
              {copiedKey === 'raw' ? '已复制' : '复制'}
            </button>
          </div>
        </div>
      )}

      {/* Create Token Form */}
      {showCreate && (
        <form onSubmit={handleCreate} className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4 text-xs">
          <h3 className="text-sm font-semibold text-slate-900 dark:text-white">签发新的 Agent Token</h3>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label className="block text-slate-500 mb-1">Token 名称（如 Antigravity-Win / ClaudeCode）*</label>
              <input
                required
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder="Antigravity-Main"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
              />
            </div>
            <div>
              <label className="block text-slate-500 mb-1">有效期（天，0 表示永不过期）</label>
              <input
                type="number"
                min={0}
                value={expiresInDays}
                onChange={(e) => setExpiresInDays(Number(e.target.value))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
              />
            </div>
          </div>

          <div>
            <label className="block text-slate-500 mb-1">限定允许访问的主机别名（都不选则允许全部已开启 AI 开关的主机）</label>
            <div className="flex flex-wrap gap-1.5">
              {aiHosts.length === 0 ? (
                <span className="text-amber-500">当前尚无主机开启「允许 AI 访问」开关</span>
              ) : (
                aiHosts.map((h) => {
                  const checked = selectedAliases.includes(h.alias);
                  return (
                    <button
                      type="button"
                      key={h.id}
                      onClick={() =>
                        setSelectedAliases((prev) =>
                          checked ? prev.filter((x) => x !== h.alias) : [...prev, h.alias],
                        )
                      }
                      className={`px-2.5 py-1 rounded-md border cursor-pointer ${
                        checked
                          ? 'bg-sky-500/20 border-sky-500 text-sky-600 dark:text-sky-300'
                          : 'border-slate-300 dark:border-slate-700 text-slate-500'
                      }`}
                    >
                      {h.alias}
                    </button>
                  );
                })
              )}
            </div>
          </div>

          <div>
            <label className="block text-slate-500 mb-1">按标签授权（逗号分隔，可选，如 nas, dev）</label>
            <input
              value={tagsText}
              onChange={(e) => setTagsText(e.target.value)}
              placeholder="留空不按标签过滤"
              className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
            />
          </div>

          <div>
            <label className="block text-slate-500 mb-1">限定允许调用的 MCP 工具（都不选则允许全部 12 个工具）</label>
            <div className="flex flex-wrap gap-1.5">
              {allTools.map((t) => {
                const checked = selectedTools.includes(t);
                return (
                  <button
                    type="button"
                    key={t}
                    onClick={() =>
                      setSelectedTools((prev) => (checked ? prev.filter((x) => x !== t) : [...prev, t]))
                    }
                    className={`px-2 py-1 rounded-md border font-mono text-[11px] cursor-pointer ${
                      checked
                        ? 'bg-emerald-500/20 border-emerald-500 text-emerald-600 dark:text-emerald-300'
                        : 'border-slate-300 dark:border-slate-700 text-slate-500'
                    }`}
                  >
                    {t}
                  </button>
                );
              })}
            </div>
          </div>

          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setShowCreate(false)}
              className="px-3 py-1.5 rounded-lg text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
            >
              取消
            </button>
            <button
              type="submit"
              className="px-4 py-1.5 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold cursor-pointer"
            >
              生成 Token
            </button>
          </div>
        </form>
      )}

      {/* Token List */}
      <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 overflow-hidden">
        <div className="px-4 py-3 border-b border-slate-200 dark:border-slate-800 flex items-center gap-2 text-sm font-semibold text-slate-900 dark:text-white">
          <KeyRound className="w-4 h-4 text-sky-500" /> 已签发 Token ({tokens.length})
        </div>
        <div className="divide-y divide-slate-200 dark:divide-slate-800 text-xs">
          {tokens.length === 0 ? (
            <div className="p-6 text-center text-slate-500">尚未签发任何 MCP Token，请点击右上角「签发 Agent Token」。</div>
          ) : (
            tokens.map((tok) => (
              <div key={tok.id} className="p-4 flex flex-wrap items-center justify-between gap-3">
                <div className="space-y-1">
                  <div className="flex items-center gap-2">
                    <span className="font-semibold text-slate-900 dark:text-white">{tok.name}</span>
                    <code className="text-[11px] text-slate-500 font-mono">{tok.token_prefix}</code>
                    {tok.revoked ? (
                      <span className="px-1.5 py-0.5 rounded bg-rose-500/15 text-rose-400 text-[10px]">已吊销</span>
                    ) : (
                      <span className="px-1.5 py-0.5 rounded bg-emerald-500/15 text-emerald-500 text-[10px]">有效</span>
                    )}
                  </div>
                  <div className="text-[11px] text-slate-500 flex flex-wrap gap-3">
                    <span>
                      主机范围:{' '}
                      {tok.allowed_aliases.length === 0 && tok.allowed_tags.length === 0
                        ? '全部 AI 主机'
                        : [...tok.allowed_aliases, ...tok.allowed_tags.map((t) => `#${t}`)].join(', ')}
                    </span>
                    <span>工具范围: {tok.allowed_tools.length === 0 ? '全部' : `${tok.allowed_tools.length} 项`}</span>
                    <span>最近使用: {tok.last_used_at ? new Date(tok.last_used_at * 1000).toLocaleString() : '未使用'}</span>
                  </div>
                </div>
                <div className="flex items-center gap-1.5">
                  {!tok.revoked && (
                    <button
                      onClick={async () => {
                        await api.revokeToken(tok.id);
                        await load();
                      }}
                      className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md border border-amber-500/40 text-amber-500 hover:bg-amber-500/10 cursor-pointer"
                    >
                      <Ban className="w-3 h-3" /> 吊销
                    </button>
                  )}
                  <button
                    onClick={async () => {
                      await api.deleteToken(tok.id);
                      await load();
                    }}
                    className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md border border-rose-500/40 text-rose-400 hover:bg-rose-500/10 cursor-pointer"
                  >
                    <Trash2 className="w-3 h-3" /> 删除
                  </button>
                </div>
              </div>
            ))
          )}
        </div>
      </div>

      {/* Ready-to-copy MCP Client Configs */}
      <div className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
          <div className="flex items-center gap-2">
            <span className="font-semibold text-slate-700 dark:text-slate-200">客户端接入配置模板</span>
            {usingPlaceholder && (
              <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md bg-amber-500/15 text-amber-600 dark:text-amber-400 text-[11px]">
                <AlertTriangle className="w-3 h-3" /> 当前为占位符，签发或粘贴真实 Token 后复制
              </span>
            )}
          </div>
          <input
            type="password"
            value={previewToken}
            onChange={(e) => setPreviewToken(e.target.value)}
            placeholder="可选：临时粘贴已有 ccssh_... Token 自动填入"
            className="w-64 rounded-lg border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-900 px-2.5 py-1 text-[11px] font-mono text-slate-800 dark:text-slate-100 focus:outline-none focus:border-sky-500"
          />
        </div>

        {copyError && (
          <div className="rounded-lg bg-rose-500/10 border border-rose-500/30 px-3 py-2 text-xs text-rose-400">{copyError}</div>
        )}

        <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
          <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 space-y-2">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-slate-900 dark:text-white">
                方式 1：Streamable HTTP（Antigravity / Cursor / Claude 推荐）
              </span>
              <button
                type="button"
                onClick={() => void handleCopy('http', httpConfig)}
                className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-md text-[11px] font-medium transition cursor-pointer ${
                  copiedKey === 'http'
                    ? 'bg-emerald-500/20 text-emerald-500'
                    : 'bg-sky-500/10 text-sky-600 dark:text-sky-400 hover:bg-sky-500/20'
                }`}
              >
                {copiedKey === 'http' ? <Check className="w-3 h-3" /> : <Copy className="w-3 h-3" />}
                {copiedKey === 'http' ? '已复制' : '复制配置'}
              </button>
            </div>
            <pre className="rounded-xl bg-slate-950 text-sky-300 p-3 font-mono text-[11px] overflow-x-auto select-all">
              {httpConfig}
            </pre>
          </div>

          <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 space-y-2">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-slate-900 dark:text-white">方式 2：stdio Bridge（兼容仅支持 stdio 客户端）</span>
              <button
                type="button"
                onClick={() => void handleCopy('bridge', bridgeConfig)}
                className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-md text-[11px] font-medium transition cursor-pointer ${
                  copiedKey === 'bridge'
                    ? 'bg-emerald-500/20 text-emerald-500'
                    : 'bg-sky-500/10 text-sky-600 dark:text-sky-400 hover:bg-sky-500/20'
                }`}
              >
                {copiedKey === 'bridge' ? <Check className="w-3 h-3" /> : <Copy className="w-3 h-3" />}
                {copiedKey === 'bridge' ? '已复制' : '复制配置'}
              </button>
            </div>
            <pre className="rounded-xl bg-slate-950 text-emerald-300 p-3 font-mono text-[11px] overflow-x-auto select-all">
              {bridgeConfig}
            </pre>
          </div>
        </div>
      </div>
    </div>
  );
};
