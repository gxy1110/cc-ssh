import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Terminal as TerminalIcon,
  Plus,
  Search,
  Bot,
  ScrollText,
  Code2,
  Settings,
  PanelRight,
  PanelBottom,
  Columns2,
  Rows2,
  Square,
  Radio,
  X,
  Pencil,
  Trash2,
  Server,
  ChevronRight,
  ChevronDown,
  PanelLeftClose,
  PanelLeftOpen,
} from 'lucide-react';
import { api } from './api';
import type { AuthStatus, FileEntry, HostPublic, SessionInfo } from './types';
import { LockScreen } from './components/LockScreen';
import { HostModal } from './components/HostModal';
import { TerminalPane, type TerminalCommandBus } from './components/TerminalPane';
import { MonitorSidebar } from './components/MonitorSidebar';
import { SftpPanel } from './components/SftpPanel';
import { CodeEditorModal } from './components/CodeEditorModal';
import { ImagePreviewModal } from './components/ImagePreviewModal';
import { SnippetsPanel } from './components/SnippetsPanel';
import { MCPPanel } from './components/MCPPanel';
import { AuditPanel } from './components/AuditPanel';
import { SettingsModal } from './components/SettingsModal';

type NavView = 'terminal' | 'mcp' | 'snippets' | 'audit';
type SplitMode = 'single' | 'horizontal' | 'vertical';

function readStoredNumber(key: string, fallback: number, min: number, max: number): number {
  const raw = Number(localStorage.getItem(key));
  if (!Number.isFinite(raw) || raw < min || raw > max) return fallback;
  return raw;
}

export default function App() {
  const [authStatus, setAuthStatus] = useState<AuthStatus | null>(null);
  const [dark, setDark] = useState(() => localStorage.getItem('cc-ssh-theme') === 'dark');

  const [hosts, setHosts] = useState<HostPublic[]>([]);
  const [sessions, setSessions] = useState<SessionInfo[]>([]);
  const [openTabs, setOpenTabs] = useState<SessionInfo[]>([]);
  const [activeTabId, setActiveTabId] = useState<string | null>(null);
  const [splitMode, setSplitMode] = useState<SplitMode>('single');

  const [nav, setNav] = useState<NavView>('terminal');
  const [search, setSearch] = useState('');
  const [collapsedGroups, setCollapsedGroups] = useState<Record<string, boolean>>({});
  const [showLeftSidebar, setShowLeftSidebar] = useState(true);
  const [showMonitor, setShowMonitor] = useState(true);
  const [showSftp, setShowSftp] = useState(true);

  // Resizable panel dimensions (persisted in localStorage)
  const [leftWidth, setLeftWidth] = useState(() => readStoredNumber('cc-ssh-left-w', 248, 170, 480));
  const [rightWidth, setRightWidth] = useState(() => readStoredNumber('cc-ssh-right-w', 272, 200, 480));
  const [sftpHeight, setSftpHeight] = useState(() => readStoredNumber('cc-ssh-sftp-h', 235, 120, 680));
  const [splitRatio, setSplitRatio] = useState(() => readStoredNumber('cc-ssh-split-r', 50, 20, 80));

  const [showBroadcast, setShowBroadcast] = useState(false);
  const [broadcastInput, setBroadcastInput] = useState('');

  const [editingHost, setEditingHost] = useState<HostPublic | null | undefined>(undefined);
  const [showSettings, setShowSettings] = useState(false);
  const [editorTarget, setEditorTarget] = useState<{ hostId: string; hostAlias: string; path: string } | null>(null);
  const [imagePreviewTarget, setImagePreviewTarget] = useState<{
    hostId: string;
    hostAlias: string;
    images: FileEntry[];
    initialIndex: number;
  } | null>(null);
  const [toast, setToast] = useState<string | null>(null);

  const busMapRef = useRef<Map<string, TerminalCommandBus>>(new Map());
  const splitContainerRef = useRef<HTMLDivElement>(null);

  const showToast = useCallback((msg: string) => {
    setToast(msg);
    setTimeout(() => setToast((cur) => (cur === msg ? null : cur)), 2800);
  }, []);

  useEffect(() => {
    document.documentElement.classList.toggle('dark', dark);
    localStorage.setItem('cc-ssh-theme', dark ? 'dark' : 'light');
  }, [dark]);

  useEffect(() => {
    localStorage.setItem('cc-ssh-left-w', String(Math.round(leftWidth)));
  }, [leftWidth]);
  useEffect(() => {
    localStorage.setItem('cc-ssh-right-w', String(Math.round(rightWidth)));
  }, [rightWidth]);
  useEffect(() => {
    localStorage.setItem('cc-ssh-sftp-h', String(Math.round(sftpHeight)));
  }, [sftpHeight]);
  useEffect(() => {
    localStorage.setItem('cc-ssh-split-r', String(Math.round(splitRatio)));
  }, [splitRatio]);

  const startDrag = useCallback(
    (cursor: 'col-resize' | 'row-resize', onMove: (e: MouseEvent) => void) => (ev: React.MouseEvent) => {
      ev.preventDefault();
      document.body.style.userSelect = 'none';
      document.body.style.cursor = cursor;

      const handleMove = (moveEvent: MouseEvent) => onMove(moveEvent);
      const handleUp = () => {
        document.body.style.userSelect = '';
        document.body.style.cursor = '';
        window.removeEventListener('mousemove', handleMove);
        window.removeEventListener('mouseup', handleUp);
      };
      window.addEventListener('mousemove', handleMove);
      window.addEventListener('mouseup', handleUp);
    },
    [],
  );

  const onDragLeft = useCallback(
    (ev: React.MouseEvent) => {
      const startX = ev.clientX;
      const startW = leftWidth;
      startDrag('col-resize', (m) => {
        const next = Math.max(170, Math.min(480, startW + (m.clientX - startX)));
        setLeftWidth(next);
      })(ev);
    },
    [leftWidth, startDrag],
  );

  const onDragRight = useCallback(
    (ev: React.MouseEvent) => {
      const startX = ev.clientX;
      const startW = rightWidth;
      startDrag('col-resize', (m) => {
        const next = Math.max(200, Math.min(480, startW - (m.clientX - startX)));
        setRightWidth(next);
      })(ev);
    },
    [rightWidth, startDrag],
  );

  const onDragSftp = useCallback(
    (ev: React.MouseEvent) => {
      const startY = ev.clientY;
      const startH = sftpHeight;
      const maxH = Math.max(240, Math.floor(window.innerHeight * 0.72));
      startDrag('row-resize', (m) => {
        const next = Math.max(120, Math.min(maxH, startH - (m.clientY - startY)));
        setSftpHeight(next);
      })(ev);
    },
    [sftpHeight, startDrag],
  );

  const onDragSplit = useCallback(
    (ev: React.MouseEvent) => {
      const rect = splitContainerRef.current?.getBoundingClientRect();
      if (!rect) return;
      const isVertical = splitMode === 'vertical';
      startDrag(isVertical ? 'col-resize' : 'row-resize', (m) => {
        const pct = isVertical
          ? ((m.clientX - rect.left) / rect.width) * 100
          : ((m.clientY - rect.top) / rect.height) * 100;
        setSplitRatio(Math.max(20, Math.min(80, pct)));
      })(ev);
    },
    [splitMode, startDrag],
  );

  const refreshAuth = useCallback(async () => {
    const st = await api.authStatus();
    setAuthStatus(st);
  }, []);

  const refreshData = useCallback(async () => {
    const [hRes, sRes] = await Promise.all([api.listHosts(), api.listSessions()]);
    setHosts(hRes.hosts);
    setSessions(sRes.sessions);
  }, []);

  useEffect(() => {
    void refreshAuth();
  }, [refreshAuth]);

  useEffect(() => {
    if (!authStatus?.authenticated) return;
    void refreshData();
    const timer = window.setInterval(() => {
      api
        .listSessions()
        .then((r) => setSessions(r.sessions))
        .catch(() => {});
    }, 4000);
    return () => window.clearInterval(timer);
  }, [authStatus?.authenticated, refreshData]);

  const registerBus = useCallback((sessionId: string, bus: TerminalCommandBus | null) => {
    if (bus) busMapRef.current.set(sessionId, bus);
    else busMapRef.current.delete(sessionId);
  }, []);

  const openHostTerminal = async (host: HostPublic) => {
    try {
      const res = await api.createSession(host.id);
      setOpenTabs((prev) => [...prev, res.session]);
      setActiveTabId(res.session.id);
      setNav('terminal');
      setSessions((prev) => [res.session, ...prev]);
    } catch (err) {
      showToast(`连接 ${host.alias} 失败: ${err instanceof Error ? err.message : '未知错误'}`);
    }
  };

  const openWatchSession = (sess: SessionInfo) => {
    setOpenTabs((prev) => (prev.some((t) => t.id === sess.id) ? prev : [...prev, sess]));
    setActiveTabId(sess.id);
    setNav('terminal');
  };

  const closeTab = async (tab: SessionInfo, terminateBackend: boolean) => {
    if (terminateBackend && tab.owner_type === 'human' && !tab.closed) {
      await api.closeSession(tab.id).catch(() => {});
    }
    setOpenTabs((prev) => {
      const next = prev.filter((t) => t.id !== tab.id);
      if (activeTabId === tab.id) {
        setActiveTabId(next[next.length - 1]?.id ?? null);
      }
      return next;
    });
  };

  const handleSessionUpdated = useCallback((updated: SessionInfo) => {
    setOpenTabs((prev) => prev.map((t) => (t.id === updated.id ? updated : t)));
    setSessions((prev) => prev.map((s) => (s.id === updated.id ? updated : s)));
  }, []);

  const sendToActive = (cmd: string) => {
    if (!activeTabId) {
      showToast('请先打开至少一个终端会话');
      return;
    }
    const bus = busMapRef.current.get(activeTabId);
    if (bus) {
      bus.send(cmd);
      setNav('terminal');
      bus.focus();
    }
  };

  const broadcastToHumanTabs = (cmd: string) => {
    let sent = 0;
    openTabs.forEach((t) => {
      if (t.owner_type === 'human' && !t.closed) {
        busMapRef.current.get(t.id)?.send(cmd);
        sent++;
      }
    });
    if (sent === 0) showToast('没有可广播的人工终端会话');
    else showToast(`已向 ${sent} 个终端广播命令`);
  };

  const filteredHosts = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return hosts;
    return hosts.filter(
      (h) =>
        h.alias.toLowerCase().includes(q) ||
        h.group.toLowerCase().includes(q) ||
        h.address.toLowerCase().includes(q) ||
        h.description.toLowerCase().includes(q) ||
        h.tags.some((t) => t.toLowerCase().includes(q)),
    );
  }, [hosts, search]);

  const groupedHosts = useMemo(() => {
    return filteredHosts.reduce<Record<string, HostPublic[]>>((acc, h) => {
      const g = h.group || 'Default';
      (acc[g] ??= []).push(h);
      return acc;
    }, {});
  }, [filteredHosts]);

  const activeAI = useMemo(() => sessions.filter((s) => s.owner_type === 'ai' && !s.closed), [sessions]);
  const activeTab = openTabs.find((t) => t.id === activeTabId) ?? null;

  const visibleSplitTabs = useMemo(() => {
    if (splitMode === 'single' || openTabs.length <= 1) {
      return activeTab ? [activeTab] : [];
    }
    const primary = activeTab ?? openTabs[0];
    const secondary = openTabs.find((t) => t.id !== primary.id);
    return secondary ? [primary, secondary] : [primary];
  }, [splitMode, openTabs, activeTab]);

  if (!authStatus) {
    return (
      <div className="h-screen w-screen flex items-center justify-center bg-slate-50 dark:bg-slate-950 text-slate-500 dark:text-slate-400 text-sm">
        正在连接 cc-ssh 核心服务...
      </div>
    );
  }

  if (!authStatus.authenticated) {
    return (
      <LockScreen
        status={authStatus}
        dark={dark}
        onToggleDark={() => setDark((d) => !d)}
        onAuthenticated={() => void refreshAuth()}
      />
    );
  }

  const isSplitActive = visibleSplitTabs.length > 1;
  const splitGridStyle: React.CSSProperties | undefined = isSplitActive
    ? splitMode === 'vertical'
      ? { gridTemplateColumns: `${splitRatio}% 6px 1fr` }
      : { gridTemplateRows: `${splitRatio}% 6px 1fr` }
    : undefined;

  return (
    <div className="h-screen w-screen flex flex-col bg-slate-50 dark:bg-slate-950 text-slate-900 dark:text-slate-100 overflow-hidden">
      {/* Top Bar */}
      <header className="h-11 shrink-0 flex items-center justify-between px-3 border-b border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900">
        <div className="flex items-center gap-2">
          <button
            onClick={() => setShowLeftSidebar((v) => !v)}
            className="p-1.5 rounded-lg text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
            title="折叠/展开主机栏"
          >
            {showLeftSidebar ? <PanelLeftClose className="w-4 h-4" /> : <PanelLeftOpen className="w-4 h-4" />}
          </button>
          <div className="flex items-center gap-2 pr-2 border-r border-slate-200 dark:border-slate-800">
            <div className="h-6 w-6 rounded-md bg-sky-500/15 border border-sky-500/30 flex items-center justify-center text-sky-500">
              <TerminalIcon className="w-3.5 h-3.5" />
            </div>
            <span className="font-semibold text-sm tracking-tight">cc-ssh</span>
          </div>

          <nav className="flex items-center gap-1">
            {(
              [
                { id: 'terminal', label: '终端工作台', icon: TerminalIcon },
                { id: 'mcp', label: 'MCP 网关', icon: Bot, badge: activeAI.length },
                { id: 'snippets', label: '命令片段', icon: Code2 },
                { id: 'audit', label: '审计日志', icon: ScrollText },
              ] as const
            ).map((item) => {
              const Icon = item.icon;
              const isAct = nav === item.id;
              return (
                <button
                  key={item.id}
                  onClick={() => setNav(item.id)}
                  className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-xs font-medium transition cursor-pointer ${
                    isAct
                      ? 'bg-sky-500/15 text-sky-600 dark:text-sky-400'
                      : 'text-slate-600 dark:text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800'
                  }`}
                >
                  <Icon className="w-3.5 h-3.5" />
                  <span className="hidden sm:inline">{item.label}</span>
                  {'badge' in item && item.badge > 0 && (
                    <span className="px-1.5 py-0.2 rounded-full bg-sky-500 text-slate-950 text-[10px] font-bold">
                      {item.badge}
                    </span>
                  )}
                </button>
              );
            })}
          </nav>
        </div>

        <div className="flex items-center gap-1">
          {nav === 'terminal' && (
            <>
              <button
                onClick={() => setShowBroadcast((v) => !v)}
                title="多会话广播输入"
                className={`p-1.5 rounded-lg cursor-pointer ${
                  showBroadcast ? 'bg-violet-500/20 text-violet-500' : 'text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800'
                }`}
              >
                <Radio className="w-4 h-4" />
              </button>
              <button
                onClick={() =>
                  setSplitMode((m) => (m === 'single' ? 'vertical' : m === 'vertical' ? 'horizontal' : 'single'))
                }
                title={`分屏布局：${splitMode === 'single' ? '单屏' : splitMode === 'vertical' ? '左右分屏' : '上下分屏'}`}
                className={`p-1.5 rounded-lg cursor-pointer ${
                  splitMode !== 'single' ? 'bg-sky-500/15 text-sky-500' : 'text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800'
                }`}
              >
                {splitMode === 'single' ? (
                  <Square className="w-4 h-4" />
                ) : splitMode === 'vertical' ? (
                  <Columns2 className="w-4 h-4" />
                ) : (
                  <Rows2 className="w-4 h-4" />
                )}
              </button>
              <button
                onClick={() => setShowSftp((v) => !v)}
                title="显示/隐藏 SFTP 文件管理器"
                className={`p-1.5 rounded-lg cursor-pointer ${
                  showSftp ? 'bg-sky-500/15 text-sky-500' : 'text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800'
                }`}
              >
                <PanelBottom className="w-4 h-4" />
              </button>
              <button
                onClick={() => setShowMonitor((v) => !v)}
                title="显示/隐藏实时系统监控侧栏"
                className={`p-1.5 rounded-lg cursor-pointer ${
                  showMonitor ? 'bg-sky-500/15 text-sky-500' : 'text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800'
                }`}
              >
                <PanelRight className="w-4 h-4" />
              </button>
            </>
          )}
          <button
            onClick={() => setShowSettings(true)}
            title="安全设置 & 备份恢复"
            className="p-1.5 rounded-lg text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
          >
            <Settings className="w-4 h-4" />
          </button>
        </div>
      </header>

      {/* Main Body */}
      <div className="flex-1 min-h-0 flex overflow-hidden">
        {/* Left Host Sidebar (Resizable) */}
        {showLeftSidebar && (
          <>
            <aside
              style={{ width: `${leftWidth}px` }}
              className="shrink-0 flex flex-col bg-white dark:bg-slate-900/70 min-w-0"
            >
              <div className="p-2.5 space-y-2 border-b border-slate-200 dark:border-slate-800">
                <div className="flex items-center gap-1.5">
                  <div className="relative flex-1 min-w-0">
                    <Search className="w-3.5 h-3.5 text-slate-400 absolute left-2.5 top-1/2 -translate-y-1/2" />
                    <input
                      value={search}
                      onChange={(e) => setSearch(e.target.value)}
                      placeholder="搜索别名 / 标签 / IP..."
                      className="w-full rounded-lg border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 pl-8 pr-2 py-1.5 text-xs focus:outline-none focus:border-sky-500"
                    />
                  </div>
                  <button
                    onClick={() => setEditingHost(null)}
                    title="新建主机"
                    className="p-1.5 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 cursor-pointer shrink-0"
                  >
                    <Plus className="w-4 h-4" />
                  </button>
                </div>
              </div>

              <div className="flex-1 overflow-y-auto p-2 space-y-2 text-xs">
                {activeAI.length > 0 && (
                  <div className="rounded-xl border border-sky-500/30 bg-sky-500/10 p-2 space-y-1">
                    <div className="text-[10px] font-semibold uppercase tracking-wider text-sky-600 dark:text-sky-400 flex items-center gap-1">
                      <Bot className="w-3 h-3" /> AI 活跃会话 ({activeAI.length})
                    </div>
                    {activeAI.map((s) => (
                      <button
                        key={s.id}
                        onClick={() => openWatchSession(s)}
                        className="w-full text-left px-2 py-1 rounded-md hover:bg-sky-500/15 flex items-center justify-between cursor-pointer"
                      >
                        <span className="font-mono truncate">{s.host_alias}</span>
                        <span className="text-[10px] text-sky-500">{s.taken_over_by ? '已接管' : '围观'}</span>
                      </button>
                    ))}
                  </div>
                )}

                {Object.keys(groupedHosts).length === 0 ? (
                  <div className="py-10 text-center text-slate-500 space-y-2">
                    <Server className="w-6 h-6 mx-auto opacity-40" />
                    <div>暂无主机</div>
                    <button onClick={() => setEditingHost(null)} className="text-sky-500 hover:underline cursor-pointer">
                      + 添加第一台服务器
                    </button>
                  </div>
                ) : (
                  Object.entries(groupedHosts).map(([grp, list]) => {
                    const collapsed = Boolean(collapsedGroups[grp]);
                    return (
                      <div key={grp}>
                        <button
                          onClick={() => setCollapsedGroups((p) => ({ ...p, [grp]: !collapsed }))}
                          className="w-full flex items-center justify-between px-1.5 py-1 text-[11px] font-semibold text-slate-500 hover:text-slate-800 dark:hover:text-slate-200 cursor-pointer"
                        >
                          <span className="inline-flex items-center gap-1 truncate">
                            {collapsed ? <ChevronRight className="w-3 h-3 shrink-0" /> : <ChevronDown className="w-3 h-3 shrink-0" />}
                            <span className="truncate">{grp}</span>
                          </span>
                          <span className="text-[10px] opacity-70">{list.length}</span>
                        </button>
                        {!collapsed && (
                          <div className="space-y-0.5 mt-0.5">
                            {list.map((h) => (
                              <div
                                key={h.id}
                                onClick={() => void openHostTerminal(h)}
                                className="group flex items-center justify-between gap-1.5 px-2 py-1.5 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800/70 cursor-pointer"
                              >
                                <div className="min-w-0">
                                  <div className="flex items-center gap-1.5">
                                    <span className="font-medium text-slate-800 dark:text-slate-100 truncate">
                                      {h.alias}
                                    </span>
                                    {h.ai_enabled && (
                                      <span
                                        title="已开放给 AI MCP（仅别名可见）"
                                        className="px-1 py-0.2 rounded bg-sky-500/15 text-sky-500 text-[9px] font-bold shrink-0"
                                      >
                                        AI
                                      </span>
                                    )}
                                  </div>
                                  <div className="text-[10px] font-mono text-slate-400 truncate">
                                    {h.username}@{h.address}:{h.port}
                                  </div>
                                </div>
                                <div className="flex items-center gap-0.5 opacity-0 group-hover:opacity-100 shrink-0">
                                  <button
                                    onClick={(ev) => {
                                      ev.stopPropagation();
                                      setEditingHost(h);
                                    }}
                                    title="编辑"
                                    className="p-1 rounded hover:bg-slate-200 dark:hover:bg-slate-700 text-slate-400 hover:text-sky-500 cursor-pointer"
                                  >
                                    <Pencil className="w-3 h-3" />
                                  </button>
                                  <button
                                    onClick={async (ev) => {
                                      ev.stopPropagation();
                                      if (!window.confirm(`确认删除主机 ${h.alias}？`)) return;
                                      await api.deleteHost(h.id);
                                      await refreshData();
                                    }}
                                    title="删除"
                                    className="p-1 rounded hover:bg-rose-500/20 text-slate-400 hover:text-rose-400 cursor-pointer"
                                  >
                                    <Trash2 className="w-3 h-3" />
                                  </button>
                                </div>
                              </div>
                            ))}
                          </div>
                        )}
                      </div>
                    );
                  })
                )}
              </div>
            </aside>
            {/* Left Sidebar Resize Handle */}
            <div
              onMouseDown={onDragLeft}
              onDoubleClick={() => setLeftWidth(248)}
              title="拖拽调节左侧栏宽度（双击恢复默认）"
              className="w-1.5 shrink-0 cursor-col-resize bg-slate-200/80 dark:bg-slate-800/90 hover:bg-sky-500/60 active:bg-sky-500 transition-colors"
            />
          </>
        )}

        {/* Main Workspace Area */}
        <main className="flex-1 min-w-0 flex flex-col overflow-hidden">
          {nav === 'mcp' && <MCPPanel hosts={hosts} aiSessions={activeAI} onWatchSession={openWatchSession} />}
          {nav === 'snippets' && <SnippetsPanel onSendActive={sendToActive} onBroadcastAll={broadcastToHumanTabs} />}
          {nav === 'audit' && <AuditPanel />}

          {nav === 'terminal' && (
            <div className="flex-1 min-h-0 flex overflow-hidden">
              {/* Center: Tabs + Terminal(s) + Resizable SFTP */}
              <div className="flex-1 min-w-0 flex flex-col overflow-hidden">
                {/* Tab Bar */}
                <div className="h-9 shrink-0 flex items-center gap-1 px-2 border-b border-slate-200 dark:border-slate-800 bg-slate-100/70 dark:bg-slate-900/50 overflow-x-auto">
                  {openTabs.length === 0 ? (
                    <span className="text-xs text-slate-400 px-2">点击左侧主机即可建立 SSH 终端连接</span>
                  ) : (
                    openTabs.map((t) => {
                      const isAct = t.id === activeTabId;
                      return (
                        <div
                          key={t.id}
                          onClick={() => setActiveTabId(t.id)}
                          className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-md text-xs cursor-pointer shrink-0 border ${
                            isAct
                              ? 'bg-white dark:bg-slate-950 border-slate-300 dark:border-slate-700 text-slate-900 dark:text-white font-medium'
                              : 'border-transparent text-slate-500 hover:bg-slate-200/60 dark:hover:bg-slate-800/60'
                          }`}
                        >
                          {t.owner_type === 'ai' ? (
                            <Bot className="w-3.5 h-3.5 text-sky-500" />
                          ) : (
                            <TerminalIcon className="w-3.5 h-3.5 text-emerald-500" />
                          )}
                          <span>{t.host_alias}</span>
                          <button
                            onClick={(ev) => {
                              ev.stopPropagation();
                              void closeTab(t, true);
                            }}
                            className="p-0.5 rounded hover:bg-slate-200 dark:hover:bg-slate-800 text-slate-400 cursor-pointer"
                          >
                            <X className="w-3 h-3" />
                          </button>
                        </div>
                      );
                    })
                  )}
                </div>

                {/* Broadcast Input Bar */}
                {showBroadcast && (
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      if (!broadcastInput) return;
                      broadcastToHumanTabs(broadcastInput + '\n');
                      setBroadcastInput('');
                    }}
                    className="flex items-center gap-2 px-3 py-1.5 bg-violet-500/10 border-b border-violet-500/25 text-xs shrink-0"
                  >
                    <Radio className="w-3.5 h-3.5 text-violet-500 shrink-0" />
                    <input
                      value={broadcastInput}
                      onChange={(e) => setBroadcastInput(e.target.value)}
                      placeholder="多会话广播：输入命令按 Enter 同时发送到所有已打开的人工终端..."
                      className="flex-1 bg-white dark:bg-slate-950 border border-violet-500/30 rounded px-2.5 py-1 font-mono text-slate-900 dark:text-white focus:outline-none focus:border-violet-500"
                    />
                    <button
                      type="submit"
                      className="px-3 py-1 rounded bg-violet-500 hover:bg-violet-400 text-white font-semibold cursor-pointer"
                    >
                      广播发送
                    </button>
                  </form>
                )}

                {/* Terminal Viewport (Single or Resizable Split) */}
                <div className="flex-1 min-h-0 flex flex-col overflow-hidden">
                  <div ref={splitContainerRef} className="flex-1 min-h-0 relative">
                    {openTabs.length === 0 ? (
                      <div className="h-full flex flex-col items-center justify-center p-6 text-center space-y-3">
                        <div className="h-14 w-14 rounded-2xl bg-sky-500/10 border border-sky-500/25 flex items-center justify-center text-sky-500">
                          <TerminalIcon className="w-7 h-7" />
                        </div>
                        <div className="text-base font-semibold text-slate-800 dark:text-slate-100">欢迎使用 cc-ssh</div>
                        <p className="text-xs text-slate-500 max-w-md leading-relaxed">
                          在左侧添加你的服务器并点击连接；若需要让 AI 智能体间接访问服务器，只需开启主机的「允许 AI 访问」并在「MCP 网关」签发一个 Token。
                        </p>
                        <div className="flex items-center gap-2 pt-1">
                          <button
                            onClick={() => setEditingHost(null)}
                            className="inline-flex items-center gap-1.5 px-4 py-2 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold text-xs cursor-pointer"
                          >
                            <Plus className="w-4 h-4" /> 添加服务器
                          </button>
                          <button
                            onClick={() => setNav('mcp')}
                            className="inline-flex items-center gap-1.5 px-4 py-2 rounded-lg border border-slate-300 dark:border-slate-700 text-xs font-medium hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
                          >
                            <Bot className="w-4 h-4 text-sky-500" /> 配置 MCP 智能体
                          </button>
                        </div>
                      </div>
                    ) : (
                      <div className="h-full w-full grid" style={splitGridStyle}>
                        {openTabs.map((t) => {
                          const visIndex = visibleSplitTabs.findIndex((vt) => vt.id === t.id);
                          const isVisible = visIndex !== -1;
                          const gridAreaStyle: React.CSSProperties | undefined =
                            isSplitActive && isVisible
                              ? splitMode === 'vertical'
                                ? { gridColumn: visIndex === 0 ? 1 : 3, gridRow: 1 }
                                : { gridRow: visIndex === 0 ? 1 : 3, gridColumn: 1 }
                              : undefined;

                          return (
                            <div
                              key={t.id}
                              onClick={() => setActiveTabId(t.id)}
                              style={gridAreaStyle}
                              className={`min-h-0 min-w-0 h-full w-full ${isVisible ? 'block' : 'hidden'}`}
                            >
                              <TerminalPane
                                session={t}
                                dark={dark}
                                active={t.id === activeTabId}
                                onSessionChange={handleSessionUpdated}
                                onClosed={(id) => {
                                  const tab = openTabs.find((x) => x.id === id);
                                  if (tab) void closeTab(tab, false);
                                }}
                                registerBus={registerBus}
                              />
                            </div>
                          );
                        })}

                        {isSplitActive && (
                          <div
                            onMouseDown={onDragSplit}
                            onDoubleClick={() => setSplitRatio(50)}
                            title="拖拽调节分屏比例（双击恢复 50/50）"
                            style={
                              splitMode === 'vertical'
                                ? { gridColumn: 2, gridRow: 1 }
                                : { gridRow: 2, gridColumn: 1 }
                            }
                            className={`${
                              splitMode === 'vertical' ? 'cursor-col-resize' : 'cursor-row-resize'
                            } bg-slate-200 dark:bg-slate-800 hover:bg-sky-500/60 active:bg-sky-500 transition-colors`}
                          />
                        )}
                      </div>
                    )}
                  </div>

                  {/* Bottom Resizable Docked SFTP Panel */}
                  {showSftp && (
                    <>
                      <div
                        onMouseDown={onDragSftp}
                        onDoubleClick={() => setSftpHeight(235)}
                        title="拖拽调节 SFTP 面板高度（双击恢复默认）"
                        className="h-1.5 shrink-0 cursor-row-resize bg-slate-200/80 dark:bg-slate-800/90 hover:bg-sky-500/60 active:bg-sky-500 transition-colors"
                      />
                      <div
                        style={{ height: `${sftpHeight}px` }}
                        className="shrink-0 bg-white dark:bg-slate-950 min-h-0 overflow-hidden"
                      >
                        <SftpPanel
                          hostId={activeTab?.host_id ?? null}
                          hostAlias={activeTab?.host_alias}
                          onEditFile={(hostId, hostAlias, path) => setEditorTarget({ hostId, hostAlias, path })}
                          onPreviewImages={(hostId, hostAlias, images, initialIndex) =>
                            setImagePreviewTarget({ hostId, hostAlias, images, initialIndex })
                          }
                        />
                      </div>
                    </>
                  )}
                </div>
              </div>

              {/* Right Resizable Monitor Sidebar */}
              {showMonitor && (
                <>
                  <div
                    onMouseDown={onDragRight}
                    onDoubleClick={() => setRightWidth(272)}
                    title="拖拽调节监控侧栏宽度（双击恢复默认）"
                    className="w-1.5 shrink-0 cursor-col-resize bg-slate-200/80 dark:bg-slate-800/90 hover:bg-sky-500/60 active:bg-sky-500 transition-colors"
                  />
                  <aside
                    style={{ width: `${rightWidth}px` }}
                    className="shrink-0 bg-white dark:bg-slate-900/70 min-w-0 overflow-hidden"
                  >
                    <MonitorSidebar hostId={activeTab?.host_id ?? null} hostAlias={activeTab?.host_alias} />
                  </aside>
                </>
              )}
            </div>
          )}
        </main>
      </div>

      {/* Modals */}
      {editingHost !== undefined && (
        <HostModal
          host={editingHost}
          allHosts={hosts}
          onClose={() => setEditingHost(undefined)}
          onSaved={async () => {
            setEditingHost(undefined);
            await refreshData();
          }}
        />
      )}

      {editorTarget && (
        <CodeEditorModal
          hostId={editorTarget.hostId}
          hostAlias={editorTarget.hostAlias}
          filePath={editorTarget.path}
          dark={dark}
          onClose={() => setEditorTarget(null)}
        />
      )}

      {imagePreviewTarget && (
        <ImagePreviewModal
          hostId={imagePreviewTarget.hostId}
          hostAlias={imagePreviewTarget.hostAlias}
          images={imagePreviewTarget.images}
          initialIndex={imagePreviewTarget.initialIndex}
          onClose={() => setImagePreviewTarget(null)}
          onOpenAsText={(filePath) =>
            setEditorTarget({
              hostId: imagePreviewTarget.hostId,
              hostAlias: imagePreviewTarget.hostAlias,
              path: filePath,
            })
          }
        />
      )}

      {showSettings && (
        <SettingsModal
          status={authStatus}
          dark={dark}
          onToggleDark={() => setDark((d) => !d)}
          onStatusRefresh={() => void refreshAuth()}
          onLocked={() => {
            setShowSettings(false);
            setOpenTabs([]);
            setActiveTabId(null);
            void refreshAuth();
          }}
          onDataImported={() => void refreshData()}
          onClose={() => setShowSettings(false)}
        />
      )}

      {toast && (
        <div className="fixed bottom-4 right-4 z-50 rounded-xl bg-slate-900 dark:bg-slate-800 text-white px-4 py-2.5 text-xs shadow-xl border border-slate-700">
          {toast}
        </div>
      )}
    </div>
  );
}
