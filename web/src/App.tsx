import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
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
import type { AndroidPalette, AuthStatus, FileEntry, HostPublic, SessionInfo } from './types';
import { LockScreen } from './components/LockScreen';
import { HostModal } from './components/HostModal';
import { TerminalPane, QUICK_KEYS, type TerminalCommandBus } from './components/TerminalPane';
import { MonitorSidebar } from './components/MonitorSidebar';
import { SftpPanel } from './components/SftpPanel';
import { embedded, emitEmbeddedSignal, MobileDock, MobileHeader, Tools, useViewport, type NavView } from './components/MobileWorkspace';
import { ImagePreviewModal } from './components/ImagePreviewModal';
import { SnippetsPanel } from './components/SnippetsPanel';
import { MCPPanel } from './components/MCPPanel';
import { AuditPanel } from './components/AuditPanel';
import { SettingsModal } from './components/SettingsModal';

const CodeEditorModal = lazy(() =>
  import('./components/CodeEditorModal').then((m) => ({ default: m.CodeEditorModal })),
);
type SplitMode = 'single' | 'horizontal' | 'vertical';

function readStoredNumber(key: string, fallback: number, min: number, max: number): number {
  const raw = Number(localStorage.getItem(key));
  if (!Number.isFinite(raw) || raw < min || raw > max) return fallback;
  return raw;
}

export default function App() {
  const { mobile, width, height, typing } = useViewport();
  const [tools, setTools] = useState<HTMLDivElement | null>(null);
  const [configuring, setConfiguring] = useState(false);
  const [shortcuts, setShortcuts] = useState(() => {
    const valid = QUICK_KEYS.map((k) => k.label);
    const saved = localStorage
      .getItem('ssh-shortcuts')
      ?.split(',')
      .filter((k) => valid.includes(k));
    return saved?.length
      ? saved
      : ['ESC', 'TAB', 'Ctrl+C', '↑', '↓', ...valid.filter((k) => !['ESC', 'TAB', 'Ctrl+C', '↑', '↓'].includes(k))];
  });
  useEffect(() => {
    localStorage.setItem('ssh-shortcuts', shortcuts.join(','));
  }, [shortcuts]);
  const [focus, setFocus] = useState(false);
  const [fontSize, setFontSize] = useState(() => readStoredNumber('cc-ssh-font', 13.5, 10, 22));
  const [failed, setFailed] = useState(false);
  const restored = useRef(false);
  const [authStatus, setAuthStatus] = useState<AuthStatus | null>(null);
  const [dark, setDark] = useState(() => localStorage.getItem('cc-ssh-theme') === 'dark');
  const [androidPalette, setAndroidPalette] = useState<AndroidPalette | null>(null);

  const [hosts, setHosts] = useState<HostPublic[]>([]);
  const [sessions, setSessions] = useState<SessionInfo[]>([]);
  const [fileHostId, setFileHostId] = useState<string | null>(null);
  const [openTabs, setOpenTabs] = useState<SessionInfo[]>([]);
  const [activeTabId, setActiveTabId] = useState<string | null>(null);
  useEffect(() => {
    if (openTabs.length && !openTabs.some((t) => t.id === activeTabId))
      setActiveTabId(openTabs[openTabs.length - 1].id);
  }, [activeTabId, openTabs]);
  const draggedTab = useRef<string | null>(null);
  const [splitMode, setSplitMode] = useState<SplitMode>('single');

  const [nav, setNav] = useState<NavView>(mobile && !embedded ? 'hosts' : 'terminal');
  const [search, setSearch] = useState('');
  const [collapsedGroups, setCollapsedGroups] = useState<Record<string, boolean>>({});
  const [showLeftSidebar, setShowLeftSidebar] = useState(() => localStorage.getItem('ssh-left') !== 'hide');
  const [monitorChoice, setMonitorChoice] = useState<boolean | null>(() => {
    const choice = localStorage.getItem('ssh-monitor');
    return choice === null ? null : choice === 'show';
  });
  const showMonitor = monitorChoice ?? width >= 1280;
  const [showSftp, setShowSftp] = useState(() => localStorage.getItem('ssh-sftp') !== 'hide');
  useEffect(() => {
    localStorage.setItem('ssh-left', showLeftSidebar ? 'show' : 'hide');
    localStorage.setItem('ssh-sftp', showSftp ? 'show' : 'hide');
    if (monitorChoice === null) localStorage.removeItem('ssh-monitor');
    else localStorage.setItem('ssh-monitor', monitorChoice ? 'show' : 'hide');
  }, [showLeftSidebar, showSftp, monitorChoice]);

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

  useEffect(() => {
    if (!embedded) return;
    const state = !authStatus && !failed ? 'loading' : focus ? 'focus' : nav;
    document.title = 'cc-ssh:' + state;
  }, [focus, nav, authStatus, failed]);

  const tabletSidebar = !embedded && !focus && mobile && width >= 760 && height >= 500 && nav === 'terminal';
  const sidebar = mobile ? nav === 'hosts' || tabletSidebar : showLeftSidebar && !focus;
  const setPage = useCallback((next: NavView) => {
    setNav(next);
    if (next !== 'terminal') setFocus(false);
  }, []);
  useEffect(() => {
    localStorage.setItem('cc-ssh-font', String(fontSize));
  }, [fontSize]);
  useEffect(() => {
    if (!mobile && ['files', 'hosts', 'monitor', 'more'].includes(nav)) setPage('terminal');
  }, [mobile, nav, setPage]);

  useEffect(() => {
    const key = (ev: KeyboardEvent) => {
      if (nav === 'terminal' && ev.altKey && ev.key === 'Enter') {
        ev.preventDefault();
        setFocus((v) => !v);
      }
    };
    window.addEventListener('keydown', key);
    return () => window.removeEventListener('keydown', key);
  }, [nav]);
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
    setFailed(false);
    try {
      setAuthStatus(await api.authStatus());
    } catch {
      setFailed(true);
    }
  }, []);

  const refreshData = useCallback(async () => {
    const [hRes, sRes] = await Promise.all([api.listHosts(), api.listSessions()]);
    setHosts(hRes.hosts);
    setSessions(sRes.sessions);
    if (!restored.current) {
      restored.current = true;
      const saved = sessionStorage.getItem('ssh-tabs')?.split(',') ?? [];
      const tabs = saved.flatMap((id) => sRes.sessions.filter((t) => t.id === id && !t.closed));
      if (tabs.length) {
        const last = sessionStorage.getItem('ssh-active');
        setOpenTabs((prev) => (prev.length ? prev : tabs));
        setActiveTabId((prev) => prev ?? tabs.find((t) => t.id === last)?.id ?? tabs[0].id);
      }
    }
  }, []);

  useEffect(() => {
    void refreshAuth();
  }, [refreshAuth]);

  useEffect(() => {
    if (!authStatus?.authenticated) return;
    void refreshData().catch(() => showToast('加载主机失败，请重试'));
    const timer = window.setInterval(() => {
      api
        .listSessions()
        .then(({ sessions: list }) => {
          setSessions(list);
          setOpenTabs((tabs) =>
            tabs.map((tab) => {
              const info = list.find((s) => s.id === tab.id);
              return info && (tab.closed !== info.closed || info.taken_over_by !== tab.taken_over_by) ? info : tab;
            }),
          );
        })
        .catch(() => {});
    }, 4000);
    return () => window.clearInterval(timer);
  }, [authStatus?.authenticated, refreshData, showToast]);

  useEffect(() => {
    const lock = () => {
      restored.current = false;
      sessionStorage.removeItem('ssh-tabs');
      sessionStorage.removeItem('ssh-active');
      setOpenTabs([]);
      setActiveTabId(null);
      setHosts([]);
      setSessions([]);
      setConfiguring(false);
      setBroadcastInput('');
      setSearch('');
      setShowBroadcast(false);
      setEditorTarget(null);
      setImagePreviewTarget(null);
      setShowSettings(false);
      setEditingHost(undefined);
      setAuthStatus(null);
      setPage(mobile && !embedded ? 'hosts' : 'terminal');
      void refreshAuth();
    };
    window.addEventListener('ssh-locked', lock);
    return () => window.removeEventListener('ssh-locked', lock);
  }, [refreshAuth, setPage, mobile]);

  useEffect(() => {
    if (!restored.current || !authStatus?.authenticated) return;
    sessionStorage.setItem('ssh-tabs', openTabs.map((t) => t.id).join(','));
    sessionStorage.setItem('ssh-active', activeTabId ?? '');
  }, [openTabs, activeTabId, authStatus]);

  const registerBus = useCallback((sessionId: string, bus: TerminalCommandBus | null) => {
    if (bus) busMapRef.current.set(sessionId, bus);
    else busMapRef.current.delete(sessionId);
  }, []);

  const opening = useRef(new Set<string>());
  const openHostTerminal = async (host: HostPublic) => {
    if (opening.current.has(host.id)) return;
    opening.current.add(host.id);
    try {
      const res = await api.createSession(host.id);
      setOpenTabs((prev) => [...prev, res.session]);
      setActiveTabId(res.session.id);
      setNav('terminal');
      setSessions((prev) => [res.session, ...prev]);
    } catch (err) {
      showToast(`连接 ${host.alias} 失败: ${err instanceof Error ? err.message : '未知错误'}`);
    } finally {
      opening.current.delete(host.id);
    }
  };

  const openWatchSession = useCallback((sess: SessionInfo) => {
    setOpenTabs((prev) => (prev.some((t) => t.id === sess.id) ? prev : [...prev, sess]));
    setActiveTabId(sess.id);
    setNav('terminal');
  }, []);

  useEffect(() => {
    if (!embedded || !authStatus?.authenticated) return;
    let generation = 0;
    const receive = async () => {
      const android = window as Window & {
        sshCommand?: {
          view?: 'files' | 'terminal';
          session?: string;
          host?: string;
          closeSessionId?: string;
          closeAllSessions?: boolean;
          sendText?: string;
          dark: boolean;
          material?: boolean;
          palette?: AndroidPalette;
        };
      };
      const cmd = android.sshCommand;
      if (!cmd) return;
      delete android.sshCommand;
      document.documentElement.dataset.android = cmd.material ? 'material' : 'miuix';
      if (cmd.palette) {
        setAndroidPalette(cmd.palette);
        const root = document.documentElement.style;
        root.setProperty('--dk-bg', cmd.palette.bg);
        root.setProperty('--dk-surface', cmd.palette.surface);
        root.setProperty('--dk-surface-container', cmd.palette.surfaceContainer);
        root.setProperty('--dk-surface-high', cmd.palette.surfaceHigh);
        root.setProperty('--dk-on-surface', cmd.palette.onSurface);
        root.setProperty('--dk-on-surface-variant', cmd.palette.onSurfaceVariant);
        root.setProperty('--dk-primary', cmd.palette.primary);
        root.setProperty('--dk-on-primary', cmd.palette.onPrimary);
        root.setProperty('--dk-primary-container', cmd.palette.primaryContainer);
        root.setProperty('--dk-on-primary-container', cmd.palette.onPrimaryContainer);
        root.setProperty('--dk-secondary-container', cmd.palette.secondaryContainer);
        root.setProperty('--dk-on-secondary-container', cmd.palette.onSecondaryContainer);
        root.setProperty('--dk-outline', cmd.palette.outline);
        root.setProperty('--dk-error', cmd.palette.error);
      }
      setDark(cmd.dark);
      if (cmd.closeAllSessions) {
        setOpenTabs([]);
        setActiveTabId(null);
        queueMicrotask(() => emitEmbeddedSignal('empty'));
        return;
      }
      if (cmd.closeSessionId) {
        const closedId = cmd.closeSessionId;
        setOpenTabs((prev) => {
          const remaining = prev.filter((t) => t.id !== closedId);
          setActiveTabId((cur) => (cur === closedId ? (remaining[remaining.length - 1]?.id ?? null) : cur));
          if (remaining.length === 0) queueMicrotask(() => emitEmbeddedSignal('empty'));
          return remaining;
        });
        return;
      }
      if (!cmd.view) return;
      const seq = ++generation;
      setFocus(false);
      if (cmd.view === 'files') setFileHostId(cmd.host ?? null);
      setPage(cmd.view);
      emitEmbeddedSignal(cmd.view);
      if (cmd.session) {
        try {
          const { sessions } = await api.listSessions();
          if (seq !== generation) return;
          const target = sessions.find((t) => t.id === cmd.session && !t.closed);
          if (target) {
            openWatchSession(target);
            if (cmd.sendText) {
              const payload = cmd.sendText;
              const targetId = target.id;
              let attempts = 0;
              const trySend = () => {
                if (seq !== generation) return;
                const bus = busMapRef.current.get(targetId);
                if (bus?.send(payload)) {
                  requestAnimationFrame(() => bus.focus());
                  return;
                }
                if (++attempts < 25) {
                  window.setTimeout(trySend, 160);
                }
              };
              window.setTimeout(trySend, 180);
            }
          } else showToast('会话已经结束');
        } catch {
          showToast('无法打开会话，请重试');
        }
      }
    };
    window.addEventListener('ssh-command', receive);
    void receive();
    return () => {
      generation++;
      window.removeEventListener('ssh-command', receive);
    };
  }, [authStatus?.authenticated, openWatchSession, setPage, showToast]);

  useEffect(() => {
    if (!mobile || embedded || !authStatus?.authenticated) return;
    if (
      (nav !== 'terminal' ||
        editorTarget ||
        editingHost !== undefined ||
        imagePreviewTarget ||
        showSettings ||
        configuring) &&
      !history.state?.panel
    )
      history.pushState({ panel: true }, '');
    const back = () => {
      if (editorTarget) {
        document.getElementById('close-editor')?.click();
        history.pushState({ panel: true }, '');
      } else if (editingHost !== undefined || imagePreviewTarget || showSettings || configuring) {
        setEditingHost(undefined);
        setImagePreviewTarget(null);
        setShowSettings(false);
        setConfiguring(false);
        history.pushState({ panel: true }, '');
      } else setPage('terminal');
    };
    window.addEventListener('popstate', back);
    return () => window.removeEventListener('popstate', back);
  }, [
    mobile,
    nav,
    authStatus?.authenticated,
    setPage,
    editorTarget,
    editingHost,
    imagePreviewTarget,
    showSettings,
    configuring,
  ]);

  const closeTab = async (tab: SessionInfo, terminateBackend: boolean) => {
    if (terminateBackend && tab.owner_type === 'human' && !tab.closed) {
      try {
        await api.closeSession(tab.id);
      } catch {
        showToast('未能关闭远程会话，请重试');
        return;
      }
    }
    setOpenTabs((prev) => {
      const remaining = prev.filter((t) => t.id !== tab.id);
      if (embedded && remaining.length === 0) {
        queueMicrotask(() => emitEmbeddedSignal('empty'));
      }
      setActiveTabId((current) =>
        current === tab.id ? (remaining[remaining.length - 1]?.id ?? null) : current,
      );
      return remaining;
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
    if (bus?.send(cmd)) {
      setNav('terminal');
      requestAnimationFrame(() => bus.focus());
    } else showToast('当前会话未连接或只读，命令未发送');
  };

  const broadcastToHumanTabs = (cmd: string) => {
    let sent = 0;
    openTabs.forEach((t) => {
      if (t.owner_type === 'human' && !t.closed) {
        if (busMapRef.current.get(t.id)?.send(cmd)) sent++;
      }
    });
    if (sent === 0) showToast('没有已连接的可写人工终端');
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
  const fileHost = hosts.find((host) => host.id === fileHostId);
  const activeTab = openTabs.find((t) => t.id === activeTabId) ?? null;

  const visibleSplitTabs = useMemo(() => {
    if (mobile || splitMode === 'single' || openTabs.length <= 1) {
      return activeTab ? [activeTab] : [];
    }
    const primary = activeTab ?? openTabs[0];
    const secondary = openTabs.find((t) => t.id !== primary.id);
    return secondary ? [primary, secondary] : [primary];
  }, [mobile, splitMode, openTabs, activeTab]);

  if (!authStatus) {
    return (
      <div className="h-screen w-screen flex items-center justify-center bg-slate-50 dark:bg-slate-950 text-slate-500 dark:text-slate-400 text-sm">
        {failed ? <button onClick={() => void refreshAuth()}>连接失败，点击重试</button> : '正在打开 SSH 工作区…'}
      </div>
    );
  }

  if (!authStatus.authenticated) {
    if (embedded) return <div className="p-6">会话已过期，请返回主机页重新解锁。</div>;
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
    <div
      style={{ height: embedded ? '100%' : height }}
      className={
        (mobile ? 'mobile-ssh ' : '') +
        'w-full flex flex-col bg-slate-50 dark:bg-slate-950 text-slate-900 dark:text-slate-100 overflow-hidden'
      }
    >
      {mobile && (
        <MobileHeader
          toolsRef={setTools}
          nav={nav}
          go={(view) => {
            if (embedded && view === 'terminal' && !openTabs.length) emitEmbeddedSignal('empty');
            else setPage(view);
          }}
          count={openTabs.length}
          active={activeTab}
          fileAlias={fileHost?.alias}
          focus={focus}
          toggleFocus={() => setFocus((v) => !v)}
        />
      )}
      {!mobile && (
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
              <span className="font-semibold text-sm whitespace-nowrap tracking-tight">cc-ssh</span>
            </div>

            <nav className="flex items-center gap-1">
              {(
                [
                  { id: 'terminal', label: '终端工作台', icon: TerminalIcon },
                  { id: 'snippets', label: '命令片段', icon: Code2 },
                  { id: 'audit', label: '审计日志', icon: ScrollText },
                  { id: 'mcp', label: 'MCP 扩展', icon: Bot, badge: activeAI.length },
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
                  className="text-xs text-slate-500 p-1"
                  title="重置布局"
                  onClick={() => {
                    setLeftWidth(248);
                    setRightWidth(272);
                    setSftpHeight(235);
                    setSplitRatio(50);
                    setSplitMode('single');
                    setMonitorChoice(null);
                    setShowLeftSidebar(true);
                    setShowSftp(true);
                    setFocus(false);
                  }}
                >
                  重置
                </button>
                <button
                  className="text-xs text-slate-500 p-1"
                  title="专注终端 (Alt+Enter)"
                  onClick={() => setFocus((v) => !v)}
                >
                  {focus ? '退出' : '专注'}
                </button>
                <button
                  onClick={() => setShowBroadcast((v) => !v)}
                  title="多会话广播输入"
                  className={`p-1.5 rounded-lg cursor-pointer ${
                    showBroadcast
                      ? 'bg-violet-500/20 text-violet-500'
                      : 'text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800'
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
                    splitMode !== 'single'
                      ? 'bg-sky-500/15 text-sky-500'
                      : 'text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800'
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
                    showSftp
                      ? 'bg-sky-500/15 text-sky-500'
                      : 'text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800'
                  }`}
                >
                  <PanelBottom className="w-4 h-4" />
                </button>
                <button
                  onClick={() => setMonitorChoice(!showMonitor)}
                  title="显示/隐藏实时系统监控侧栏"
                  className={`p-1.5 rounded-lg cursor-pointer ${
                    showMonitor
                      ? 'bg-sky-500/15 text-sky-500'
                      : 'text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800'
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
      )}

      {/* Main Body */}
      <div className="flex-1 min-h-0 flex overflow-hidden">
        {/* Left Host Sidebar (Resizable) */}
        {sidebar && (
          <>
            <aside
              style={{ width: mobile ? (tabletSidebar ? 248 : '100%') : Math.min(leftWidth, width * 0.32) }}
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
                    <button
                      onClick={() => setEditingHost(null)}
                      className="text-sky-500 hover:underline cursor-pointer"
                    >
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
                            {collapsed ? (
                              <ChevronRight className="w-3 h-3 shrink-0" />
                            ) : (
                              <ChevronDown className="w-3 h-3 shrink-0" />
                            )}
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
                                className="host-row group flex items-center justify-between gap-1.5 px-2 py-1.5 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800/70 cursor-pointer"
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
                                <div className="flex items-center gap-0.5 opacity-100 lg:opacity-0 lg:group-hover:opacity-100 lg:focus-within:opacity-100 shrink-0">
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
              className="hidden lg:block w-1.5 shrink-0 cursor-col-resize bg-slate-200/80 dark:bg-slate-800/90 hover:bg-sky-500/60 active:bg-sky-500 transition-colors"
            />
          </>
        )}

        {/* Main Workspace Area */}
        <main className="flex-1 min-w-0 flex flex-col overflow-hidden">
          {nav === 'more' && (
            <Tools
              alias={activeTab?.host_alias}
              configure={() => setConfiguring(true)}
              closeTab={() => {
                if (activeTab && window.confirm('关闭当前标签？人工 SSH 会话将同时结束。')) {
                  void closeTab(activeTab, true);
                  setPage('terminal');
                }
              }}
              go={setPage}
              settings={() => setShowSettings(true)}
              fontSize={fontSize}
              setFontSize={setFontSize}
            />
          )}
          {nav === 'monitor' && (
            <MonitorSidebar hostId={activeTab?.host_id ?? null} hostAlias={activeTab?.host_alias} />
          )}
          {nav === 'files' && (
            <SftpPanel
              hostId={fileHostId ?? activeTab?.host_id ?? null}
              hostAlias={fileHost?.alias ?? activeTab?.host_alias}
              onEditFile={(hostId, hostAlias, path) => setEditorTarget({ hostId, hostAlias, path })}
              onPreviewImages={(hostId, hostAlias, images, initialIndex) =>
                setImagePreviewTarget({ hostId, hostAlias, images, initialIndex })
              }
            />
          )}
          {nav === 'mcp' && <MCPPanel hosts={hosts} aiSessions={activeAI} onWatchSession={openWatchSession} />}
          {nav === 'snippets' && <SnippetsPanel onSendActive={sendToActive} onBroadcastAll={broadcastToHumanTabs} />}
          {nav === 'audit' && <AuditPanel />}

          <div className={nav === 'terminal' ? 'flex-1 min-h-0 flex overflow-hidden' : 'hidden'}>
            {/* Center: Tabs + Terminal(s) + Resizable SFTP */}
            <div className="flex-1 min-w-0 flex flex-col overflow-hidden">
              {/* Tab Bar */}
              <div
                className={
                  mobile && (focus || openTabs.length === 0)
                    ? 'hidden'
                    : 'session-tabs h-9 shrink-0 flex items-center gap-1.5 px-2 border-b border-slate-200 dark:border-slate-800 bg-slate-100/70 dark:bg-slate-900/50 overflow-x-auto'
                }
              >
                {openTabs.length === 0 ? (
                  <span className="text-xs text-slate-400 px-2">点击左侧主机即可建立 SSH 终端连接</span>
                ) : (
                  <>
                    {openTabs.map((t) => {
                      const isAct = t.id === activeTabId;
                      return (
                        <div
                          key={t.id}
                          draggable={!mobile}
                          onDragStart={() => {
                            draggedTab.current = t.id;
                          }}
                          onDragOver={(ev) => ev.preventDefault()}
                          onDrop={(ev) => {
                            ev.preventDefault();
                            const src = openTabs.find((x) => x.id === draggedTab.current);
                            if (!src || src === t) return;
                            const next = openTabs.filter((x) => x.id !== src.id);
                            next.splice(openTabs.indexOf(t), 0, src);
                            setOpenTabs(next);
                          }}
                          onDragEnd={() => {
                            draggedTab.current = null;
                          }}
                          onDoubleClick={() => {
                            const host = hosts.find((h) => h.id === t.host_id);
                            if (!mobile && host && t.owner_type === 'human') void openHostTerminal(host);
                          }}
                          onClick={() => setActiveTabId(t.id)}
                          data-active={isAct ? 'true' : 'false'}
                          className={`session-tab inline-flex items-center gap-1.5 pl-2.5 pr-1 py-1 rounded-md text-xs cursor-pointer shrink-0 border ${
                            isAct
                              ? 'bg-white dark:bg-slate-950 border-slate-300 dark:border-slate-700 text-slate-900 dark:text-white font-medium'
                              : 'border-transparent text-slate-500 hover:bg-slate-200/60 dark:hover:bg-slate-800/60'
                          }`}
                        >
                          {t.owner_type === 'ai' ? (
                            <Bot className="w-3.5 h-3.5 text-sky-500 shrink-0" />
                          ) : (
                            <TerminalIcon className="w-3.5 h-3.5 text-emerald-500 shrink-0" />
                          )}
                          <span className="max-w-[120px] truncate">{t.host_alias}</span>
                          <button
                            aria-label={'关闭 ' + t.host_alias}
                            onClick={(ev) => {
                              ev.stopPropagation();
                              void closeTab(t, true);
                            }}
                            className="tab-close p-1 rounded-full hover:bg-slate-200 dark:hover:bg-slate-800 text-slate-400 cursor-pointer shrink-0"
                          >
                            <X className="w-3 h-3" />
                          </button>
                        </div>
                      );
                    })}
                    {mobile && (
                      <button
                        aria-label="新建终端会话"
                        onClick={() => {
                          if (embedded) emitEmbeddedSignal('pick');
                          else setPage('hosts');
                        }}
                        className="tab-add inline-flex items-center justify-center w-7 h-7 rounded-full text-slate-500 hover:bg-slate-200/70 dark:hover:bg-slate-800 shrink-0 cursor-pointer"
                      >
                        <Plus className="w-3.5 h-3.5" />
                      </button>
                    )}
                  </>
                )}
              </div>

              {/* Broadcast Input Bar */}
              {!mobile && showBroadcast && (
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
                  {openTabs.length === 0 && mobile ? (
                    <div className="h-full flex flex-col justify-center items-center gap-3 px-6 text-center">
                      <TerminalIcon className="text-sky-500" size={32} />
                      <div className="font-semibold">暂无打开的 SSH 会话</div>
                      {embedded ? (
                        <button className="bg-sky-600 text-white rounded-xl px-5" onClick={() => { emitEmbeddedSignal('empty'); }}>选择主机</button>
                      ) : (
                        <button className="bg-sky-600 text-white rounded-xl px-5" onClick={() => setPage('hosts')}>
                          选择主机
                        </button>
                      )}
                    </div>
                  ) : openTabs.length === 0 ? (
                    <div className="h-full flex flex-col items-center justify-center p-6 text-center space-y-3">
                      <div className="h-14 w-14 rounded-2xl bg-sky-500/10 border border-sky-500/25 flex items-center justify-center text-sky-500">
                        <TerminalIcon className="w-7 h-7" />
                      </div>
                      <div className="text-base font-semibold text-slate-800 dark:text-slate-100">欢迎使用 cc-ssh</div>
                      <p className="text-xs text-slate-500 max-w-md leading-relaxed">
                        点击左侧主机建立 SSH 连接。使用标签切换会话，在下方管理文件，在右侧查看系统监控。
                      </p>
                      <div className="flex items-center gap-2 pt-1">
                        <button
                          onClick={() => setEditingHost(null)}
                          className="inline-flex items-center gap-1.5 px-4 py-2 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold text-xs cursor-pointer"
                        >
                          <Plus className="w-4 h-4" /> 添加服务器
                        </button>
                        <button
                          onClick={() => setNav('snippets')}
                          className="inline-flex items-center gap-1.5 px-4 py-2 rounded-lg border border-slate-300 dark:border-slate-700 text-xs font-medium hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
                        >
                          <Code2 className="w-4 h-4" /> 命令片段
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
                              palette={androidPalette}
                              active={t.id === activeTabId}
                              visible={isVisible && nav === 'terminal'}
                              touch={mobile}
                              fontSize={fontSize}
                              tools={tools}
                              shortcuts={shortcuts}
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
                            splitMode === 'vertical' ? { gridColumn: 2, gridRow: 1 } : { gridRow: 2, gridColumn: 1 }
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
                {!mobile && !focus && showSftp && height >= 480 && nav === 'terminal' && (
                  <>
                    <div
                      onMouseDown={onDragSftp}
                      onDoubleClick={() => setSftpHeight(235)}
                      title="拖拽调节 SFTP 面板高度（双击恢复默认）"
                      className="h-1.5 shrink-0 cursor-row-resize bg-slate-200/80 dark:bg-slate-800/90 hover:bg-sky-500/60 active:bg-sky-500 transition-colors"
                    />
                    <div
                      style={{ height: Math.min(sftpHeight, height * 0.48) }}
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
            {!mobile && !focus && showMonitor && nav === 'terminal' && (
              <>
                <div
                  onMouseDown={onDragRight}
                  onDoubleClick={() => setRightWidth(272)}
                  title="拖拽调节监控侧栏宽度（双击恢复默认）"
                  className="w-1.5 shrink-0 cursor-col-resize bg-slate-200/80 dark:bg-slate-800/90 hover:bg-sky-500/60 active:bg-sky-500 transition-colors"
                />
                <aside
                  style={{ width: Math.min(rightWidth, width * 0.26) }}
                  className="shrink-0 bg-white dark:bg-slate-900/70 min-w-0 overflow-hidden"
                >
                  <MonitorSidebar hostId={activeTab?.host_id ?? null} hostAlias={activeTab?.host_alias} />
                </aside>
              </>
            )}
          </div>
        </main>
      </div>

      {mobile && !embedded && !focus && !typing && <MobileDock nav={nav} go={setPage} />}
      {configuring && (
        <div
          className="fixed inset-0 z-50 bg-black/40 flex items-end justify-center"
          onClick={() => setConfiguring(false)}
        >
          <div
            className="rounded-t-2xl p-4 bg-white dark:bg-slate-900 w-full max-w-lg overflow-auto max-h-[85dvh]"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex justify-between items-center mb-3">
              <b>快捷键顺序</b>
              <button className="text-sky-500 p-2" onClick={() => setConfiguring(false)}>
                完成
              </button>
            </div>
            <p className="text-xs mb-3">按点击顺序添加，前五项常驻。再次点击移除。</p>
            <div className="flex flex-wrap gap-2">
              {QUICK_KEYS.map((k) => {
                const i = shortcuts.indexOf(k.label);
                return (
                  <button
                    className="px-3 h-11 rounded-lg border aria-pressed:bg-sky-500/15 aria-pressed:text-sky-600"
                    aria-pressed={i >= 0}
                    key={k.label}
                    onClick={() =>
                      setShortcuts((old) =>
                        i < 0 ? [...old, k.label] : old.length === 1 ? old : old.filter((x) => x !== k.label),
                      )
                    }
                  >
                    {i >= 0 && i + 1 + ' · '}
                    {k.label}
                  </button>
                );
              })}
            </div>
          </div>
        </div>
      )}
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
        <Suspense
          fallback={
            <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/70 text-white">
              打开编辑器…
            </div>
          }
        >
          <CodeEditorModal
            hostId={editorTarget.hostId}
            hostAlias={editorTarget.hostAlias}
            filePath={editorTarget.path}
            dark={dark}
            onClose={() => setEditorTarget(null)}
          />
        </Suspense>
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
            window.dispatchEvent(new Event('ssh-locked'));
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
