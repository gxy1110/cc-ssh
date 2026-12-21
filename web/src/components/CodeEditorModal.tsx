import React, { useEffect, useRef, useState } from 'react';
import { X, Save, Loader2, FileCode2 } from 'lucide-react';
import { Compartment, EditorState, type Extension } from '@codemirror/state';
import { EditorView, keymap, lineNumbers, highlightActiveLineGutter, highlightActiveLine } from '@codemirror/view';
import { defaultKeymap, history, historyKeymap } from '@codemirror/commands';
import { searchKeymap, highlightSelectionMatches } from '@codemirror/search';
import {
  StreamLanguage,
  defaultHighlightStyle,
  syntaxHighlighting,
  bracketMatching,
  foldGutter,
} from '@codemirror/language';
import { oneDark } from '@codemirror/theme-one-dark';
import { javascript } from '@codemirror/lang-javascript';
import { json } from '@codemirror/lang-json';
import { python } from '@codemirror/lang-python';
import { yaml } from '@codemirror/lang-yaml';
import { xml } from '@codemirror/lang-xml';
import { markdown } from '@codemirror/lang-markdown';
import { sql } from '@codemirror/lang-sql';
import { shell } from '@codemirror/legacy-modes/mode/shell';
import { nginx } from '@codemirror/legacy-modes/mode/nginx';
import { dockerFile } from '@codemirror/legacy-modes/mode/dockerfile';
import { toml } from '@codemirror/legacy-modes/mode/toml';
import { properties } from '@codemirror/legacy-modes/mode/properties';
import { api } from '../api';

interface Props {
  hostId: string;
  hostAlias: string;
  filePath: string;
  dark: boolean;
  onClose: () => void;
  onSaved?: () => void;
}

function languageForPath(path: string): Extension[] {
  const lower = path.toLowerCase();
  const base = lower.split('/').pop() ?? '';
  if (base === 'dockerfile' || base.startsWith('dockerfile.')) return [StreamLanguage.define(dockerFile)];
  if (lower.endsWith('.json') || lower.endsWith('.jsonc')) return [json()];
  if (lower.endsWith('.yml') || lower.endsWith('.yaml')) return [yaml()];
  if (lower.endsWith('.js') || lower.endsWith('.mjs') || lower.endsWith('.cjs')) return [javascript()];
  if (lower.endsWith('.ts') || lower.endsWith('.tsx'))
    return [javascript({ typescript: true, jsx: lower.endsWith('.tsx') })];
  if (lower.endsWith('.py')) return [python()];
  if (lower.endsWith('.sql')) return [sql()];
  if (lower.endsWith('.xml') || lower.endsWith('.html') || lower.endsWith('.svg')) return [xml()];
  if (lower.endsWith('.md')) return [markdown()];
  if (
    lower.endsWith('.sh') ||
    lower.endsWith('.bash') ||
    lower.endsWith('.zsh') ||
    base.startsWith('.bash') ||
    base.startsWith('.env')
  ) {
    return [StreamLanguage.define(shell)];
  }
  if (lower.includes('nginx') || lower.endsWith('.conf')) return [StreamLanguage.define(nginx)];
  if (lower.endsWith('.toml')) return [StreamLanguage.define(toml)];
  if (lower.endsWith('.ini') || lower.endsWith('.properties') || lower.endsWith('.service'))
    return [StreamLanguage.define(properties)];
  return [];
}

export const CodeEditorModal: React.FC<Props> = ({ hostId, hostAlias, filePath, dark, onClose, onSaved }) => {
  const hostRef = useRef<HTMLDivElement>(null);
  const viewRef = useRef<EditorView | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [backup, setBackup] = useState(true);
  const [dirty, setDirty] = useState(false);
  const [truncated, setTruncated] = useState(false);
  const [error, setError] = useState('');
  const [savedNotice, setSavedNotice] = useState(false);

  const theme = useRef(new Compartment());
  const darkRef = useRef(dark);
  darkRef.current = dark;
  useEffect(() => {
    viewRef.current?.dispatch({ effects: theme.current.reconfigure(dark ? oneDark : []) });
  }, [dark]);

  const pending = useRef(false);
  const doSave = async () => {
    const view = viewRef.current;
    if (!view || view.state.readOnly || loading || pending.current || truncated) return;
    pending.current = true;
    setSaving(true);
    setError('');
    try {
      const doc = view.state.doc;
      const content = doc.toString();
      await api.sftpWrite(hostId, filePath, content, backup);
      if (viewRef.current !== view || view.state.doc !== doc) return;
      setDirty(false);
      setSavedNotice(true);
      setTimeout(() => setSavedNotice(false), 1800);
      onSaved?.();
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存失败');
    } finally {
      pending.current = false;
      setSaving(false);
    }
  };

  const saveRef = useRef(doSave);
  saveRef.current = doSave;
  const close = () => {
    if (!pending.current && (!dirty || window.confirm('放弃未保存的修改？'))) onClose();
  };
  useEffect(() => {
    const warn = (e: BeforeUnloadEvent) => {
      if (dirty) {
        e.preventDefault();
        e.returnValue = '';
      }
    };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirty]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError('');

    api
      .sftpRead(hostId, filePath)
      .then((res) => {
        if (cancelled || !hostRef.current) return;
        setTruncated(res.truncated);

        const extensions: Extension[] = [
          EditorState.readOnly.of(res.truncated),
          EditorView.editable.of(!res.truncated),
          lineNumbers(),
          highlightActiveLineGutter(),
          highlightActiveLine(),
          foldGutter(),
          history(),
          bracketMatching(),
          highlightSelectionMatches(),
          syntaxHighlighting(defaultHighlightStyle, { fallback: true }),
          ...languageForPath(filePath),
          keymap.of([
            ...defaultKeymap,
            ...historyKeymap,
            ...searchKeymap,
            {
              key: 'Mod-s',
              run: () => {
                void saveRef.current();
                return true;
              },
            },
          ]),
          EditorView.updateListener.of((u) => {
            if (u.docChanged) setDirty(true);
          }),
          EditorView.theme({
            '&': { height: '100%', fontSize: '13px' },
            '.cm-scroller': {
              overflow: 'auto',
              fontFamily: 'ui-monospace, SFMono-Regular, Menlo, Consolas, monospace',
            },
          }),
        ];
        extensions.push(theme.current.of(darkRef.current ? oneDark : []));

        viewRef.current?.destroy();
        viewRef.current = new EditorView({
          state: EditorState.create({ doc: res.content, extensions }),
          parent: hostRef.current,
        });
      })
      .catch((err) => {
        if (!cancelled) setError(err instanceof Error ? err.message : '读取文件失败');
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
      viewRef.current?.destroy();
      viewRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [hostId, filePath]);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 backdrop-blur-sm p-3 sm:p-6">
      <div className="w-full max-w-5xl h-[85dvh] max-sm:h-full flex flex-col rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 shadow-2xl overflow-hidden">
        <div className="flex items-center justify-between gap-3 px-4 py-2.5 border-b border-slate-200 dark:border-slate-800">
          <div className="flex items-center gap-2 min-w-0">
            <FileCode2 className="w-4 h-4 text-sky-500 shrink-0" />
            <span className="text-xs font-semibold text-sky-600 dark:text-sky-400 truncate max-w-[28vw]">
              {hostAlias}
            </span>
            <span className="text-xs font-mono text-slate-600 dark:text-slate-300 truncate">{filePath}</span>
            {dirty && (
              <span className="text-[10px] px-1.5 py-0.5 rounded bg-amber-500/20 text-amber-500 shrink-0">未保存</span>
            )}
            {savedNotice && (
              <span className="text-[10px] px-1.5 py-0.5 rounded bg-emerald-500/20 text-emerald-400 shrink-0">
                已保存
              </span>
            )}
          </div>

          <div className="flex items-center gap-3 shrink-0">
            <label className="hidden sm:flex items-center gap-1.5 text-xs text-slate-500 cursor-pointer">
              <input
                type="checkbox"
                checked={backup}
                onChange={(e) => setBackup(e.target.checked)}
                className="accent-sky-500"
              />
              保存前生成 .bak
            </label>
            <button
              onClick={doSave}
              disabled={saving || loading || truncated}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-sky-500 hover:bg-sky-400 disabled:opacity-50 text-slate-950 font-semibold text-xs cursor-pointer"
            >
              {saving ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Save className="w-3.5 h-3.5" />}
              保存 (Ctrl+S)
            </button>
            <button
              id="close-editor"
              aria-label="关闭编辑器"
              onClick={close}
              disabled={saving}
              className="p-1.5 rounded-lg text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
            >
              <X className="w-4 h-4" />
            </button>
          </div>
        </div>

        {truncated && (
          <div className="px-4 py-1.5 text-xs bg-amber-500/15 text-amber-500 border-b border-amber-500/20">
            文件超过 2MB 预览上限，当前为截断只读模式以避免覆盖丢失数据。
          </div>
        )}
        {error && (
          <div className="px-4 py-1.5 text-xs bg-rose-500/15 text-rose-400 border-b border-rose-500/20">{error}</div>
        )}

        <div className="relative flex-1 min-h-0">
          {loading && (
            <div className="absolute inset-0 flex items-center justify-center bg-slate-900/40 z-10">
              <Loader2 className="w-6 h-6 animate-spin text-sky-400" />
            </div>
          )}
          <div ref={hostRef} className="h-full w-full" />
        </div>
      </div>
    </div>
  );
};
