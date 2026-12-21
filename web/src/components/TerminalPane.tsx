import { createPortal } from 'react-dom';
import React, { useEffect, useRef, useState } from 'react';
import { Terminal } from '@xterm/xterm';
import { FitAddon } from '@xterm/addon-fit';
import { WebLinksAddon } from '@xterm/addon-web-links';
import { Bot, Hand, Undo2, Square, Keyboard, Copy, Check, ClipboardPaste, X } from 'lucide-react';
import { api, wsUrl } from '../api';
import { copyToClipboard, readFromClipboard } from '../utils/clipboard';
import type { AndroidPalette, SessionInfo } from '../types';

export interface TerminalCommandBus {
  send: (text: string) => boolean;
  focus: () => void;
}

interface Props {
  session: SessionInfo;
  dark: boolean;
  palette?: AndroidPalette | null;
  active: boolean;
  visible: boolean;
  touch: boolean;
  fontSize: number;
  tools: HTMLDivElement | null;
  shortcuts: string[];
  onSessionChange: (updated: SessionInfo) => void;
  onClosed: (sessionId: string) => void;
  registerBus?: (sessionId: string, bus: TerminalCommandBus | null) => void;
}

function hexAlpha(hex: string | undefined, alpha: number, fallback: string): string {
  if (!hex) return fallback;
  const clean = hex.replace('#', '');
  if (clean.length !== 6) return fallback;
  const r = parseInt(clean.slice(0, 2), 16);
  const g = parseInt(clean.slice(2, 4), 16);
  const b = parseInt(clean.slice(4, 6), 16);
  if ([r, g, b].some(Number.isNaN)) return fallback;
  return `rgba(${r}, ${g}, ${b}, ${alpha})`;
}

function buildTerminalTheme(dark: boolean, palette?: AndroidPalette | null) {
  const base = dark ? DARK_THEME : LIGHT_THEME;
  if (!palette) return base;
  return {
    ...base,
    background: dark ? palette.bg : palette.surface,
    foreground: palette.onSurface,
    cursor: palette.primary,
    cursorAccent: palette.onPrimary,
    selectionBackground: hexAlpha(palette.primary, dark ? 0.42 : 0.32, base.selectionBackground),
    selectionForeground: palette.onSurface,
  };
}

const DARK_THEME = {
  background: '#090d16',
  foreground: '#e2e8f0',
  cursor: '#38bdf8',
  selectionBackground: 'rgba(56, 189, 248, 0.38)',
  selectionForeground: '#ffffff',
  black: '#1e293b',
  red: '#f87171',
  green: '#34d399',
  yellow: '#fbbf24',
  blue: '#60a5fa',
  magenta: '#c084fc',
  cyan: '#22d3ee',
  white: '#e2e8f0',
  brightBlack: '#64748b',
  brightRed: '#fca5a5',
  brightGreen: '#6ee7b7',
  brightYellow: '#fde68a',
  brightBlue: '#93c5fd',
  brightMagenta: '#d8b4fe',
  brightCyan: '#67e8f9',
  brightWhite: '#f8fafc',
};

const LIGHT_THEME = {
  background: '#ffffff',
  foreground: '#0f172a',
  cursor: '#0284c7',
  selectionBackground: 'rgba(2, 132, 199, 0.32)',
  selectionForeground: '#0f172a',
  black: '#0f172a',
  red: '#dc2626',
  green: '#059669',
  yellow: '#d97706',
  blue: '#2563eb',
  magenta: '#9333ea',
  cyan: '#0891b2',
  white: '#cbd5e1',
  brightBlack: '#475569',
  brightRed: '#ef4444',
  brightGreen: '#10b981',
  brightYellow: '#f59e0b',
  brightBlue: '#3b82f6',
  brightMagenta: '#a855f7',
  brightCyan: '#06b6d4',
  brightWhite: '#f8fafc',
};

export const QUICK_KEYS = [
  { label: 'ESC', seq: '\x1b' },
  { label: 'TAB', seq: '\t' },
  { label: 'Ctrl+C', seq: '\x03' },
  { label: 'Ctrl+D', seq: '\x04' },
  { label: 'Ctrl+Z', seq: '\x1a' },
  { label: 'Ctrl+L', seq: '\x0c' },
  { label: '↑', seq: '\x1b[A' },
  { label: '↓', seq: '\x1b[B' },
  { label: '←', seq: '\x1b[D' },
  { label: '→', seq: '\x1b[C' },
  { label: '|', seq: '|' },
  { label: '/', seq: '/' },
  { label: '-', seq: '-' },
  { label: 'Ctrl+R', seq: '\x12' },
  { label: 'Ctrl+A', seq: '\x01' },
  { label: 'Ctrl+E', seq: '\x05' },
];

export const TerminalPane: React.FC<Props> = ({
  session,
  dark,
  palette,
  active,
  visible,
  touch,
  fontSize,
  tools,
  shortcuts,
  onSessionChange,
  onClosed,
  registerBus,
}) => {
  const containerRef = useRef<HTMLDivElement>(null);
  const termRef = useRef<Terminal | null>(null);
  const wsRef = useRef<WebSocket | null>(null);
  const selectPreRef = useRef<HTMLPreElement>(null);

  const [reconnect, setReconnect] = useState(0);
  const [meta, setMeta] = useState<SessionInfo>(session);
  const [connected, setConnected] = useState(false);
  const [selectMode, setSelectMode] = useState(false);
  const [selectText, setSelectText] = useState('');
  const [hasSelection, setHasSelection] = useState(false);
  const [copiedNotice, setCopiedNotice] = useState(false);
  const [showQuickKeys, setShowQuickKeys] = useState(touch && localStorage.getItem('ssh-show-keys') !== 'hide');
  useEffect(() => {
    setShowQuickKeys(touch && localStorage.getItem('ssh-show-keys') !== 'hide');
  }, [touch]);

  const isAI = meta.owner_type === 'ai';
  const isWatchOnly = isAI && !meta.taken_over_by;
  const writable = useRef(false);
  const showing = useRef(false);
  const fitNow = useRef<() => void>(() => {});
  const paletteRef = useRef(palette);
  paletteRef.current = palette;
  const darkRef = useRef(dark);
  darkRef.current = dark;
  writable.current = !isWatchOnly && !meta.closed;
  showing.current = visible;

  useEffect(() => {
    setMeta(session);
  }, [session]);

  useEffect(() => {
    if (termRef.current) {
      termRef.current.options.theme = buildTerminalTheme(dark, palette);
    }
  }, [dark, palette]);

  const flashCopied = () => {
    setCopiedNotice(true);
    window.setTimeout(() => setCopiedNotice(false), 1500);
  };

  const extractBufferText = () => {
    const term = termRef.current;
    if (!term) return '';
    const buf = term.buffer.active;
    const total = buf.length;
    const start = Math.max(0, total - 300);
    const lines: string[] = [];
    for (let i = start; i < total; i++) {
      const line = buf.getLine(i);
      if (!line) continue;
      const text = line.translateToString(true);
      if (line.isWrapped && lines.length > 0) {
        lines[lines.length - 1] += text;
      } else {
        lines.push(text);
      }
    }
    while (lines.length > 0 && lines[lines.length - 1] === '') lines.pop();
    return lines.join('\n');
  };

  const openSelectMode = () => {
    setSelectText(extractBufferText());
    setSelectMode(true);
    requestAnimationFrame(() => {
      if (selectPreRef.current) {
        selectPreRef.current.scrollTop = selectPreRef.current.scrollHeight;
      }
    });
  };

  const copyCurrentSelection = async () => {
    let text = '';
    if (selectMode) {
      text = window.getSelection()?.toString() || selectText;
    } else if (termRef.current?.hasSelection()) {
      text = termRef.current.getSelection();
    } else {
      text = window.getSelection()?.toString() || '';
    }
    if (!text) return;
    if (await copyToClipboard(text)) {
      flashCopied();
      if (!selectMode) termRef.current?.clearSelection();
    }
  };

  const handlePaste = async () => {
    const text = await readFromClipboard();
    if (text) sendInput(text);
  };

  useEffect(() => {
    if (termRef.current) termRef.current.options.fontSize = fontSize;
    if (!visible) return;
    const id = requestAnimationFrame(() => {
      fitNow.current();
      if (active && !touch) termRef.current?.focus();
    });
    return () => cancelAnimationFrame(id);
  }, [active, visible, touch, fontSize, isWatchOnly]);

  useEffect(() => {
    if (!containerRef.current) return;

    const term = new Terminal({
      cursorBlink: true,
      fontSize,
      lineHeight: 1.25,
      fontFamily: "'JetBrains Mono', 'Cascadia Code', ui-monospace, SFMono-Regular, Menlo, Consolas, monospace",
      theme: buildTerminalTheme(darkRef.current, paletteRef.current),
      scrollback: 5000,
    });
    const fitAddon = new FitAddon();
    const webLinks = new WebLinksAddon();
    term.loadAddon(fitAddon);
    term.loadAddon(webLinks);
    term.open(containerRef.current);

    termRef.current = term;
    const selDisp = term.onSelectionChange(() => {
      setHasSelection(term.hasSelection());
    });

    let disposed = false;
    let ended = session.closed;
    let attempt = 0;
    let timer = 0;
    let frame = 0;
    let size = '';
    const container = containerRef.current;
    const fit = () => {
      if (disposed || !showing.current || container.clientWidth < 48 || container.clientHeight < 30) return;
      fitAddon.fit();
      const ws = wsRef.current;
      const next = term.cols + 'x' + term.rows;
      if (ws?.readyState === WebSocket.OPEN && size !== next && writable.current) {
        ws.send(JSON.stringify({ type: 'resize', cols: term.cols, rows: term.rows }));
        size = next;
      }
    };
    fitNow.current = fit;
    const scheduleFit = () => {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(fit);
    };
    const input = (data: string) => {
      const ws = wsRef.current;
      if (disposed || ended || !writable.current || ws?.readyState !== WebSocket.OPEN) return false;
      try {
        ws.send(JSON.stringify({ type: 'input', data }));
        return true;
      } catch {
        return false;
      }
    };
    const connect = () => {
      if (disposed || ended) return;
      const ws = new WebSocket(wsUrl('/api/ws/terminal/' + encodeURIComponent(session.id)));
      ws.binaryType = 'arraybuffer';
      wsRef.current = ws;
      ws.onopen = () => {
        if (disposed) return;
        // Reattaching delivers the server's current scrollback. Never replay input.
        if (attempt) term.reset();
        attempt = 0;
        size = '';
        setConnected(true);
        scheduleFit();
      };
      ws.onmessage = (ev) => {
        if (disposed) return;
        if (ev.data instanceof ArrayBuffer) {
          term.write(new Uint8Array(ev.data));
          return;
        }
        try {
          const msg = JSON.parse(String(ev.data));
          if ((msg.type === 'meta' || msg.type === 'closed') && msg.session) {
            setMeta(msg.session);
            onSessionChange(msg.session);
          }
          if (msg.type === 'closed') {
            ended = true;
            setConnected(false);
            term.writeln('\r\n[会话已结束]');
            ws.close();
          }
        } catch {
          term.write(String(ev.data));
        }
      };
      ws.onclose = () => {
        if (disposed) return;
        setConnected(false);
        if (!ended && attempt < 6) {
          timer = window.setTimeout(connect, Math.min(1000 * 2 ** attempt++, 15000));
        }
      };
    };
    connect();
    const dataDisp = term.onData(input);
    const ro = new ResizeObserver(scheduleFit);
    ro.observe(container);
    registerBus?.(session.id, { send: input, focus: () => term.focus() });
    return () => {
      disposed = true;
      clearTimeout(timer);
      cancelAnimationFrame(frame);
      registerBus?.(session.id, null);
      ro.disconnect();
      dataDisp.dispose();
      selDisp.dispose();
      wsRef.current?.close();
      term.dispose();
      termRef.current = null;
      wsRef.current = null;
    };
  }, [session.id, reconnect]);

  const sendInput = (seq: string) => {
    if (writable.current && wsRef.current?.readyState === WebSocket.OPEN) {
      wsRef.current.send(JSON.stringify({ type: 'input', data: seq }));
      termRef.current?.focus();
    }
  };

  const handleTakeOver = async () => {
    const res = await api.takeoverSession(meta.id);
    setMeta(res.session);
    onSessionChange(res.session);
    termRef.current?.focus();
  };

  const handleRelease = async () => {
    const res = await api.releaseSession(meta.id);
    setMeta(res.session);
    onSessionChange(res.session);
  };

  const handleKill = async () => {
    await api.closeSession(meta.id);
    onClosed(meta.id);
  };

  const toolbar = (
    <div
      className={
        touch
          ? 'flex items-center'
          : isAI
            ? 'flex items-center justify-end px-2'
            : 'absolute right-3 top-2 z-10 flex items-center gap-1 opacity-60 hover:opacity-100 transition'
      }
    >
      {!connected && !meta.closed && (
        <button className="text-xs px-2 shrink-0" onClick={() => setReconnect((x) => x + 1)}>
          重连
        </button>
      )}
      <button
        onClick={() => {
          if (!connected && !meta.closed) setReconnect((x) => x + 1);
        }}
        disabled={connected || meta.closed}
        className={`status-indicator h-2 w-2 rounded-full mr-1 ${connected && !meta.closed ? 'bg-emerald-400' : 'bg-slate-500'}`}
        aria-label={connected ? '已连接' : '重新连接'}
        title={connected && !meta.closed ? '已连接' : '断开 · 点击重连'}
      />
      <button
        onClick={() => (selectMode ? setSelectMode(false) : openSelectMode())}
        title={selectMode ? '退出文本选择' : '选择并复制终端文本'}
        aria-pressed={selectMode}
        className={`p-1 rounded bg-slate-200/80 dark:bg-slate-800/80 hover:text-sky-500 cursor-pointer ${
          selectMode ? 'text-sky-500' : 'text-slate-600 dark:text-slate-300'
        }`}
      >
        {copiedNotice ? <Check className="w-3.5 h-3.5 text-emerald-500" /> : <Copy className="w-3.5 h-3.5" />}
      </button>
      <button
        onClick={() => {
          if (touch) localStorage.setItem('ssh-show-keys', showQuickKeys ? 'hide' : 'show');
          setShowQuickKeys(!showQuickKeys);
        }}
        title="触控快捷按键栏"
        aria-pressed={showQuickKeys}
        className={`p-1 rounded bg-slate-200/80 dark:bg-slate-800/80 hover:text-sky-500 cursor-pointer ${
          showQuickKeys ? 'text-sky-500' : 'text-slate-600 dark:text-slate-300'
        }`}
      >
        <Keyboard className="w-3.5 h-3.5" />
      </button>
    </div>
  );
  const keys = shortcuts.flatMap((label) => QUICK_KEYS.filter((k) => k.label === label));

  return (
    <div
      className="terminal-surface h-full w-full flex flex-col min-h-0 bg-white dark:bg-[#090d16] relative"
      style={palette ? { backgroundColor: dark ? palette.bg : palette.surface } : undefined}
    >
      {/* AI Live Watch / Takeover Bar */}
      {isAI && (
        <div
          className={`flex flex-wrap items-center justify-between gap-2 px-3 py-1.5 text-xs border-b ${
            meta.taken_over_by
              ? 'bg-amber-500/15 border-amber-500/30 text-amber-600 dark:text-amber-300'
              : 'bg-sky-500/10 border-sky-500/25 text-sky-700 dark:text-sky-300'
          }`}
        >
          <div className="flex items-center gap-2 min-w-0">
            <Bot className="w-4 h-4 shrink-0" />
            <span className="font-semibold truncate">
              AI 会话 ({meta.owner_name || 'MCP'}) · {meta.host_alias}
            </span>
            <span className="px-1.5 py-0.5 rounded text-[10px] font-medium bg-black/10 dark:bg-white/10">
              {meta.closed ? '已结束' : meta.taken_over_by ? `已由人工接管（AI 写入已锁定）` : '实时围观中（只读）'}
            </span>
          </div>
          <div className="flex items-center gap-1.5 shrink-0">
            {!meta.closed && isWatchOnly && (
              <button
                onClick={handleTakeOver}
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-amber-500 hover:bg-amber-400 text-slate-950 font-semibold text-[11px] cursor-pointer"
              >
                <Hand className="w-3 h-3" /> 人工接管
              </button>
            )}
            {!meta.closed && !isWatchOnly && (
              <button
                onClick={handleRelease}
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-sky-500/20 hover:bg-sky-500/30 text-sky-700 dark:text-sky-300 font-medium text-[11px] cursor-pointer"
              >
                <Undo2 className="w-3 h-3" /> 归还 AI
              </button>
            )}
            {!meta.closed && (
              <button
                onClick={handleKill}
                className="inline-flex items-center gap-1 px-2 py-1 rounded-md bg-rose-500/20 hover:bg-rose-500/30 text-rose-600 dark:text-rose-300 font-medium text-[11px] cursor-pointer"
              >
                <Square className="w-3 h-3" /> 终止
              </button>
            )}
          </div>
        </div>
      )}

      {touch ? active && visible && tools && createPortal(toolbar, tools) : toolbar}

      {/* Floating Copy Pill when text is selected in xterm */}
      {!selectMode && hasSelection && (
        <button
          onPointerDown={(e) => e.preventDefault()}
          onClick={() => void copyCurrentSelection()}
          className="terminal-copy-pill absolute right-3 bottom-12 z-20 inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full bg-sky-600 text-white text-xs font-medium shadow-lg cursor-pointer"
        >
          <Copy className="w-3.5 h-3.5" /> 复制选中
        </button>
      )}

      {/* xterm Container */}
      <div ref={containerRef} className="flex-1 min-h-0 w-full overflow-hidden" />

      {/* Touch-friendly Native Text Selection & Copy Overlay */}
      {selectMode && (
        <div className="terminal-select-overlay absolute inset-0 z-30 flex flex-col">
          <div className="terminal-select-bar flex items-center justify-between gap-2 px-3 py-2 border-b text-xs shrink-0">
            <span className="font-medium truncate">长按拖动选择终端文字</span>
            <div className="flex items-center gap-1.5 shrink-0">
              <button
                onClick={() => void copyCurrentSelection()}
                className="terminal-select-primary inline-flex items-center gap-1 px-2.5 py-1 rounded-full font-medium cursor-pointer"
              >
                {copiedNotice ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
                {copiedNotice ? '已复制' : '复制选中'}
              </button>
              <button
                onClick={() => {
                  void copyToClipboard(selectText).then((ok) => {
                    if (ok) flashCopied();
                  });
                }}
                className="terminal-select-secondary px-2.5 py-1 rounded-full cursor-pointer"
              >
                全部复制
              </button>
              <button
                onClick={() => setSelectMode(false)}
                aria-label="关闭文本选择"
                className="p-1 rounded-full cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
          </div>
          <pre
            ref={selectPreRef}
            style={{ fontSize: `${fontSize}px` }}
            className="terminal-select-body flex-1 min-h-0 overflow-auto p-3 m-0 font-mono leading-relaxed whitespace-pre-wrap break-all select-text"
          >
            {selectText || '(当前终端缓冲为空)'}
          </pre>
        </div>
      )}

      {/* Mobile / Touch Horizontally Scrollable Quick Keys Bar */}
      {showQuickKeys && !isWatchOnly && !selectMode && (
        <div className="terminal-keys flex flex-nowrap items-center gap-1 px-2 py-1 overflow-x-auto border-t border-slate-200 dark:border-slate-800 bg-slate-100 dark:bg-slate-900 shrink-0">
          {(touch ? keys : QUICK_KEYS).map((k) => (
            <button
              key={k.label}
              disabled={!connected || meta.closed}
              onPointerDown={(e) => e.preventDefault()}
              onClick={() => sendInput(k.seq)}
              className="px-2 py-0.5 rounded-md bg-white dark:bg-slate-800 border border-slate-300 dark:border-slate-700 text-[11px] font-mono text-slate-700 dark:text-slate-200 hover:border-sky-500 shrink-0 cursor-pointer"
            >
              {k.label}
            </button>
          ))}
          <button
            disabled={!connected || meta.closed}
            onPointerDown={(e) => e.preventDefault()}
            onClick={() => void handlePaste()}
            title="粘贴剪贴板内容到终端"
            className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md bg-white dark:bg-slate-800 border border-slate-300 dark:border-slate-700 text-[11px] font-mono text-slate-700 dark:text-slate-200 hover:border-sky-500 shrink-0 cursor-pointer"
          >
            <ClipboardPaste className="w-3 h-3" /> 粘贴
          </button>
        </div>
      )}
    </div>
  );
};
