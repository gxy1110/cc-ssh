import { useEffect, useState } from 'react';
import {
  Activity,
  Bot,
  ChevronLeft,
  Code2,
  Ellipsis,
  Folder,
  Maximize2,
  Minimize2,
  ScrollText,
  Server,
  Settings,
  SquareTerminal,
} from 'lucide-react';
import type { SessionInfo } from '../types';

const titles = {
  hosts: 'SSH 主机',
  terminal: '终端',
  files: 'SFTP 文件',
  monitor: '系统监控',
  more: '更多工具',
  snippets: '命令片段',
  audit: '审计日志',
  mcp: 'MCP 网关',
};
export type NavView = keyof typeof titles;
export const embedded = new URLSearchParams(location.search).get('embedded') === 'android';
let embeddedSignalSeq = 0;
export function emitEmbeddedSignal(kind: string) {
  document.title = `cc-ssh:${kind}:${++embeddedSignalSeq}`;
}
type Go = (v: NavView) => void;

function viewport() {
  const height = Math.round(window.visualViewport?.height ?? window.innerHeight);
  return { width: window.innerWidth, height, typing: !embedded && window.innerHeight - height > 125 };
}

export function useViewport() {
  const [size, setSize] = useState(viewport);
  useEffect(() => {
    const resize = () => setSize(viewport());
    window.addEventListener('resize', resize);
    window.visualViewport?.addEventListener('resize', resize);
    return () => {
      window.removeEventListener('resize', resize);
      window.visualViewport?.removeEventListener('resize', resize);
    };
  }, []);
  return { ...size, mobile: embedded || size.width < 1024 };
}

const tabs = [
  ['hosts', Server],
  ['terminal', SquareTerminal],
  ['files', Folder],
  ['monitor', Activity],
  ['more', Ellipsis],
] as const;

export function MobileDock({ nav, go }: { nav: NavView; go: Go }) {
  return (
    <nav className="phone-dock" aria-label="工作区">
      {tabs.map(([id, Icon], i) => (
        <button
          key={id}
          aria-current={nav === id || (id === 'more' && !tabs.some(([key]) => key === nav)) ? 'page' : undefined}
          onClick={() => go(id)}
        >
          <Icon size={19} />
          {['主机', '终端', '文件', '监控', '更多'][i]}
        </button>
      ))}
    </nav>
  );
}

type HeaderProps = {
  nav: NavView;
  go: Go;
  active: SessionInfo | null;
  fileAlias?: string;
  count: number;
  toolsRef: (node: HTMLDivElement | null) => void;
  focus: boolean;
  toggleFocus: () => void;
};
export function MobileHeader({ nav, go, active, fileAlias, count, focus, toggleFocus, toolsRef }: HeaderProps) {
  return (
    <header className="phone-top">
      {embedded && nav === 'terminal' ? (
        <button
          aria-label="返回"
          onClick={() => {
            emitEmbeddedSignal('exit');
          }}
        >
          <ChevronLeft size={20} />
        </button>
      ) : (
        nav !== 'terminal' &&
        nav !== 'hosts' && (
          <button aria-label="返回终端" onClick={() => go('terminal')}>
            <ChevronLeft size={20} />
          </button>
        )
      )}
      <div className="flex-1 min-w-0">
        <div className="font-semibold truncate">
          {nav === 'terminal' ? active?.host_alias || 'SSH 终端' : titles[nav]}
        </div>
        {!focus && (
          <div className="text-xs text-slate-500 dark:text-slate-400 truncate">
            {nav === 'terminal'
              ? count + ' 个会话'
              : ['files', 'monitor'].includes(nav)
                ? (nav === 'files' && fileAlias) || active?.host_alias || '未连接'
                : 'cc-ssh'}
          </div>
        )}
      </div>
      {embedded && (nav === 'files' || (nav === 'terminal' && !focus)) && (
        <button aria-label="选择主机" onClick={() => { emitEmbeddedSignal('pick'); }}><Server size={19} /></button>
      )}
      {nav === 'terminal' && (
        <>
          <div className="flex items-center" ref={toolsRef} />
          <button aria-label="沉浸模式" aria-pressed={focus} onClick={toggleFocus}>
            {focus ? <Minimize2 size={18} /> : <Maximize2 size={18} />}
          </button>
          {!focus && (
            <>
              <button aria-label="更多工具" onClick={() => go('more')}>
                <Ellipsis size={20} />
              </button>
            </>
          )}
        </>
      )}
    </header>
  );
}

export function Tools({
  go,
  settings,
  fontSize,
  setFontSize,
  closeTab,
  alias,
  configure,
}: {
  go: Go;
  settings: () => void;
  closeTab: () => void;
  alias?: string;
  configure: () => void;
  fontSize: number;
  setFontSize: (v: number) => void;
}) {
  return (
    <div className="phone-tools">
      <button onClick={() => go('snippets')}>
        <Code2 />
        命令片段
      </button>
      <button onClick={() => go('files')}>
        <Folder />
        SFTP 文件
      </button>
      <button onClick={() => go('monitor')}>
        <Activity />
        系统监控
      </button>
      <button onClick={configure}>
        <Settings />
        自定义快捷键
      </button>
      <label>
        终端字号 <span>{fontSize}px</span>
        <input
          type="range"
          min="10"
          max="22"
          step="0.5"
          value={fontSize}
          onChange={(e) => setFontSize(+e.target.value)}
        />
      </label>
      {alias && (
        <button className="text-rose-500" onClick={closeTab}>
          关闭当前标签 · {alias}
        </button>
      )}
      <button onClick={() => go('audit')}>
        <ScrollText />
        审计日志
      </button>
      {!embedded && (
        <>
          <button onClick={settings}>
            <Settings />
            设置与备份
          </button>
          <button onClick={() => go('mcp')}>
            <Bot />
            MCP 扩展
          </button>
        </>
      )}
    </div>
  );
}
