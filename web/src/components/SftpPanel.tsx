import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Folder,
  FileText,
  FileArchive,
  Image as ImageIcon,
  Eye,
  ArrowUp,
  RefreshCw,
  FolderPlus,
  Upload,
  Download,
  Ellipsis,
  Pencil,
  Trash2,
  Shield,
  Home,
  Loader2,
  CheckSquare,
  X,
} from 'lucide-react';
import { api } from '../api';
import { embedded } from './MobileWorkspace';
import type { FileEntry } from '../types';

interface Props {
  hostId: string | null;
  hostAlias?: string;
  onEditFile: (hostId: string, hostAlias: string, filePath: string) => void;
  onPreviewImages: (hostId: string, hostAlias: string, images: FileEntry[], initialIndex: number) => void;
}

const IMAGE_EXTS = new Set(['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg', 'bmp', 'ico', 'avif']);
const BINARY_EXTS = new Set([
  'zip',
  'tar',
  'gz',
  'tgz',
  'bz2',
  'xz',
  '7z',
  'rar',
  'pdf',
  'doc',
  'docx',
  'xls',
  'xlsx',
  'ppt',
  'pptx',
  'mp4',
  'mkv',
  'avi',
  'mov',
  'webm',
  'mp3',
  'wav',
  'flac',
  'ogg',
  'exe',
  'dll',
  'so',
  'dylib',
  'bin',
  'dmg',
  'iso',
  'apk',
  'aab',
  'aar',
  'woff',
  'woff2',
  'ttf',
  'otf',
  'eot',
  'db',
  'sqlite',
  'sqlite3',
  'jar',
  'class',
  'pyc',
  'wasm',
]);

function fileExt(name: string): string {
  const idx = name.lastIndexOf('.');
  return idx >= 0 ? name.slice(idx + 1).toLowerCase() : '';
}

function isImageEntry(e: FileEntry): boolean {
  return !e.is_dir && IMAGE_EXTS.has(fileExt(e.name));
}

function isPdfEntry(e: FileEntry): boolean {
  return !e.is_dir && fileExt(e.name) === 'pdf';
}

function isBinaryEntry(e: FileEntry): boolean {
  return !e.is_dir && BINARY_EXTS.has(fileExt(e.name));
}

function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

export const SftpPanel: React.FC<Props> = ({ hostId, hostAlias, onEditFile, onPreviewImages }) => {
  const [curPath, setCurPath] = useState('');
  const [pathInput, setPathInput] = useState('');
  const [entries, setEntries] = useState<FileEntry[]>([]);
  const [selectedPaths, setSelectedPaths] = useState<Set<string>>(new Set());
  const [lastClickedIdx, setLastClickedIdx] = useState<number | null>(null);
  const [loading, setLoading] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [batchBusy, setBatchBusy] = useState(false);
  const [dragOver, setDragOver] = useState(false);
  const [error, setError] = useState('');
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [actionsFor, setActionsFor] = useState<string | null>(null);
  const [selectMode, setSelectMode] = useState(false);
  const touchTimer = useRef(0);
  const held = useRef(false);
  const compact = window.innerWidth < 1024 || new URLSearchParams(location.search).get('embedded') === 'android';
  const showCheckboxes = !compact || selectMode || selectedPaths.size > 0;
  const currentHost = useRef(hostId);
  currentHost.current = hostId;
  const reqSeqRef = useRef(0);
  const hostLastPathRef = useRef<Map<string, string>>(new Map());

  useEffect(() => () => clearTimeout(touchTimer.current), []);

  const imageEntries = useMemo(() => entries.filter(isImageEntry), [entries]);

  const loadDir = async (targetHostId: string, dirPath: string) => {
    if (targetHostId !== currentHost.current) return;
    setActionsFor(null);
    const seq = ++reqSeqRef.current;
    setLoading(true);
    setError('');
    try {
      const res = await api.sftpList(targetHostId, dirPath);
      if (seq !== reqSeqRef.current) return; // Ignore stale response after rapid tab switch
      hostLastPathRef.current.set(targetHostId, res.path);
      setCurPath(res.path);
      setPathInput(res.path);
      setEntries(res.entries);
      setSelectedPaths(new Set());
      setSelectMode(false);
      setLastClickedIdx(null);
    } catch (err) {
      if (seq !== reqSeqRef.current) return;
      setError(err instanceof Error ? err.message : '加载目录失败');
    } finally {
      if (seq === reqSeqRef.current) setLoading(false);
    }
  };

  useEffect(() => {
    // Immediately clear previous host's directory listing so switching tabs never shows stale files.
    clearTimeout(touchTimer.current);
    reqSeqRef.current++;
    setEntries([]);
    setSelectedPaths(new Set());
    setLastClickedIdx(null);
    setError('');
    if (!hostId) {
      setCurPath('');
      setPathInput('');
      setLoading(false);
      return;
    }
    const remembered = hostLastPathRef.current.get(hostId) ?? '';
    setCurPath(remembered);
    setPathInput(remembered);
    void loadDir(hostId, remembered);
  }, [hostId]);

  if (!hostId) {
    return (
      <div className="h-full flex items-center justify-center text-xs text-slate-500 px-4 text-center">
        打开任意服务器终端后，此处将同步显示 SFTP 文件管理器（支持多选、拖拽上传、图片预览与 CodeMirror 在线编辑）
      </div>
    );
  }

  const allSelected = entries.length > 0 && selectedPaths.size === entries.length;

  const toggleAll = () => {
    if (allSelected) {
      setSelectedPaths(new Set());
    } else {
      setSelectedPaths(new Set(entries.map((e) => e.path)));
    }
    setLastClickedIdx(null);
  };

  const toggleOne = (entryPath: string, idx: number) => {
    setSelectedPaths((prev) => {
      const next = new Set(prev);
      if (next.has(entryPath)) next.delete(entryPath);
      else next.add(entryPath);
      return next;
    });
    setLastClickedIdx(idx);
  };

  const handleRowClick = (e: React.MouseEvent, entry: FileEntry, idx: number) => {
    if (e.shiftKey && lastClickedIdx !== null) {
      const [start, end] = lastClickedIdx < idx ? [lastClickedIdx, idx] : [idx, lastClickedIdx];
      setSelectedPaths((prev) => {
        const next = new Set(e.ctrlKey || e.metaKey ? prev : []);
        for (let i = start; i <= end; i++) {
          if (entries[i]) next.add(entries[i].path);
        }
        return next;
      });
      return;
    }
    if (e.ctrlKey || e.metaKey) {
      toggleOne(entry.path, idx);
      return;
    }
    setSelectedPaths(new Set([entry.path]));
    setLastClickedIdx(idx);
  };

  const openEntry = (entry: FileEntry) => {
    if (entry.is_dir) {
      void loadDir(hostId, entry.path);
      return;
    }
    if (isImageEntry(entry)) {
      const imgIdx = imageEntries.findIndex((img) => img.path === entry.path);
      onPreviewImages(hostId, hostAlias || '', imageEntries, Math.max(0, imgIdx));
      return;
    }
    if (isPdfEntry(entry)) {
      if (embedded) window.location.href = api.sftpDownloadUrl(hostId, entry.path);
      else window.open(api.sftpPreviewUrl(hostId, entry.path), '_blank', 'noopener');
      return;
    }
    if (isBinaryEntry(entry)) {
      if (window.confirm(`"${entry.name}" 属于二进制文件，直接文本打开可能乱码。是否直接下载到本地？`)) {
        window.location.href = api.sftpDownloadUrl(hostId, entry.path);
      }
      return;
    }
    onEditFile(hostId, hostAlias || '', entry.path);
  };

  const goParent = () => {
    if (!curPath || curPath === '/') return;
    const parts = curPath.replace(/\/+$/, '').split('/');
    parts.pop();
    const parent = parts.length <= 1 ? '/' : parts.join('/');
    void loadDir(hostId, parent);
  };

  const handleUploadFiles = async (files: FileList | File[]) => {
    if (!files || files.length === 0) return;
    setUploading(true);
    setError('');
    try {
      await api.sftpUpload(hostId, curPath || '.', files);
      await loadDir(hostId, curPath);
    } catch (err) {
      setError(err instanceof Error ? err.message : '上传失败');
    } finally {
      setUploading(false);
    }
  };

  const handleMkdir = async () => {
    const name = window.prompt('新建文件夹名称');
    if (!name?.trim()) return;
    const next = curPath === '/' ? `/${name.trim()}` : `${curPath}/${name.trim()}`;
    try {
      await api.sftpMkdir(hostId, next);
      await loadDir(hostId, curPath);
    } catch (err) {
      setError(err instanceof Error ? err.message : '创建目录失败');
    }
  };

  const handleRename = async (entry: FileEntry) => {
    const newName = window.prompt('重命名为', entry.name);
    if (!newName?.trim() || newName.trim() === entry.name) return;
    const base = curPath === '/' ? '' : curPath;
    try {
      await api.sftpRename(hostId, entry.path, `${base}/${newName.trim()}`);
      await loadDir(hostId, curPath);
    } catch (err) {
      setError(err instanceof Error ? err.message : '重命名失败');
    }
  };

  const handleChmod = async (entry: FileEntry) => {
    const mode = window.prompt(`修改 ${entry.name} 权限（八进制，如 0644 / 0755）`, entry.perm_octal);
    if (!mode?.trim()) return;
    try {
      await api.sftpChmod(hostId, entry.path, mode.trim());
      await loadDir(hostId, curPath);
    } catch (err) {
      setError(err instanceof Error ? err.message : '修改权限失败');
    }
  };

  const handleDelete = async (entry: FileEntry) => {
    if (!window.confirm(`确认删除 ${entry.is_dir ? '目录及其所有内容' : '文件'} "${entry.path}"？`)) return;
    try {
      await api.sftpRemove(hostId, entry.path);
      await loadDir(hostId, curPath);
    } catch (err) {
      setError(err instanceof Error ? err.message : '删除失败');
    }
  };

  const selectedEntries = entries.filter((e) => selectedPaths.has(e.path));

  const handleBatchDownload = async () => {
    if (selectedEntries.length === 0) return;
    // Single regular file -> direct stream download
    if (selectedEntries.length === 1 && !selectedEntries[0].is_dir) {
      window.location.href = api.sftpDownloadUrl(hostId, selectedEntries[0].path);
      return;
    }
    if (embedded) {
      // Android intercepts this navigation and streams the POST response into the selected document.
      const query = selectedEntries.map((entry) => 'path=' + encodeURIComponent(entry.path)).join('&');
      window.location.href = '/api/sftp/' + encodeURIComponent(hostId) + '/download-zip?' + query;
      return;
    }
    setBatchBusy(true);
    setError('');
    try {
      const blob = await api.sftpDownloadZip(
        hostId,
        selectedEntries.map((e) => e.path),
      );
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `${hostAlias || 'files'}-${selectedEntries.length}items.zip`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      setError(err instanceof Error ? err.message : '打包下载失败');
    } finally {
      setBatchBusy(false);
    }
  };

  const handleBatchChmod = async () => {
    if (selectedEntries.length === 0) return;
    const mode = window.prompt(`批量修改已选 ${selectedEntries.length} 项权限（八进制，如 0644 / 0755）`, '0644');
    if (!mode?.trim()) return;
    setBatchBusy(true);
    setError('');
    try {
      await api.sftpBatchChmod(
        hostId,
        selectedEntries.map((e) => e.path),
        mode.trim(),
      );
      await loadDir(hostId, curPath);
    } catch (err) {
      setError(err instanceof Error ? err.message : '批量修改权限失败');
    } finally {
      setBatchBusy(false);
    }
  };

  const handleBatchDelete = async () => {
    if (selectedEntries.length === 0) return;
    const preview = selectedEntries
      .slice(0, 5)
      .map((e) => e.name)
      .join('、');
    const more = selectedEntries.length > 5 ? ` 等 ${selectedEntries.length} 项` : '';
    if (!window.confirm(`确认永久删除已选中的 ${preview}${more}？（目录将递归删除）`)) return;
    setBatchBusy(true);
    setError('');
    try {
      await api.sftpBatchRemove(
        hostId,
        selectedEntries.map((e) => e.path),
      );
      await loadDir(hostId, curPath);
    } catch (err) {
      setError(err instanceof Error ? err.message : '批量删除失败');
    } finally {
      setBatchBusy(false);
    }
  };

  return (
    <div
      className={`h-full flex flex-col min-h-0 text-xs relative ${dragOver ? 'ring-2 ring-sky-500 ring-inset' : ''}`}
      onDragOver={(e) => {
        e.preventDefault();
        setDragOver(true);
      }}
      onDragLeave={() => setDragOver(false)}
      onDrop={(e) => {
        e.preventDefault();
        setDragOver(false);
        if (e.dataTransfer.files.length > 0) {
          void handleUploadFiles(e.dataTransfer.files);
        }
      }}
    >
      {/* Toolbar */}
      <div className="sftp-toolbar flex items-center gap-1.5 px-2.5 py-1.5 border-b border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-900/70 shrink-0">
        {hostAlias && (
          <span className="px-2 py-0.5 rounded bg-sky-500/15 text-sky-600 dark:text-sky-400 font-mono text-[11px] font-semibold shrink-0">
            {hostAlias}
          </span>
        )}
        <button
          onClick={() => void loadDir(hostId, '')}
          title="主目录"
          className="p-1.5 rounded hover:bg-slate-200 dark:hover:bg-slate-800 text-slate-600 dark:text-slate-300 cursor-pointer"
        >
          <Home className="w-3.5 h-3.5" />
        </button>
        <button
          onClick={goParent}
          title="上级目录"
          className="p-1.5 rounded hover:bg-slate-200 dark:hover:bg-slate-800 text-slate-600 dark:text-slate-300 cursor-pointer"
        >
          <ArrowUp className="w-3.5 h-3.5" />
        </button>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void loadDir(hostId, pathInput);
          }}
          className="flex-1 min-w-0"
        >
          <input
            value={pathInput}
            onChange={(e) => setPathInput(e.target.value)}
            className="w-full font-mono text-xs rounded-md border border-slate-300 dark:border-slate-700 bg-white dark:bg-slate-950 px-2.5 py-1 text-slate-800 dark:text-slate-100 focus:outline-none focus:border-sky-500"
          />
        </form>
        <button
          onClick={() => void loadDir(hostId, curPath)}
          title="刷新"
          className="p-1.5 rounded hover:bg-slate-200 dark:hover:bg-slate-800 text-slate-600 dark:text-slate-300 cursor-pointer"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
        </button>
        <button
          onClick={handleMkdir}
          title="新建文件夹"
          className="p-1.5 rounded hover:bg-slate-200 dark:hover:bg-slate-800 text-slate-600 dark:text-slate-300 cursor-pointer"
        >
          <FolderPlus className="w-3.5 h-3.5" />
        </button>
        {compact && (
          <button
            onClick={() => {
              if (showCheckboxes) {
                setSelectMode(false);
                setSelectedPaths(new Set());
              } else {
                setSelectMode(true);
              }
            }}
            title={showCheckboxes ? '退出多选' : '多选'}
            className={`p-1.5 rounded hover:bg-slate-200 dark:hover:bg-slate-800 cursor-pointer ${
              showCheckboxes ? 'text-sky-600 dark:text-sky-400' : 'text-slate-600 dark:text-slate-300'
            }`}
          >
            <CheckSquare className="w-3.5 h-3.5" />
          </button>
        )}
        <button
          onClick={() => fileInputRef.current?.click()}
          disabled={uploading}
          title="上传文件（也支持直接拖拽文件到此面板）"
          className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-sky-500/15 hover:bg-sky-500/25 text-sky-600 dark:text-sky-400 font-medium cursor-pointer"
        >
          {uploading ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Upload className="w-3.5 h-3.5" />}
          上传
        </button>
        <input
          ref={fileInputRef}
          type="file"
          multiple
          className="hidden"
          onChange={(e) => {
            if (e.target.files) void handleUploadFiles(e.target.files);
            e.target.value = '';
          }}
        />
      </div>

      {/* Multi-Select Bulk Action Bar */}
      {selectedPaths.size > 0 && (
        <div className="flex flex-wrap items-center justify-between gap-2 px-3 py-1.5 bg-sky-500/10 border-b border-sky-500/25 text-xs shrink-0">
          <div className="flex items-center gap-2 text-sky-700 dark:text-sky-300 font-medium">
            <CheckSquare className="w-3.5 h-3.5" />
            <span>已选 {selectedPaths.size} 项</span>
            <span className="hidden sm:inline text-[11px] text-slate-500 font-normal">
              （支持 Ctrl 多选 / Shift 连选）
            </span>
          </div>
          <div className="flex items-center gap-1.5">
            <button
              onClick={() => void handleBatchDownload()}
              disabled={batchBusy}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-emerald-500/15 hover:bg-emerald-500/25 text-emerald-600 dark:text-emerald-400 font-medium cursor-pointer"
            >
              {batchBusy ? <Loader2 className="w-3 h-3 animate-spin" /> : <Download className="w-3 h-3" />}
              {selectedEntries.length === 1 && !selectedEntries[0].is_dir ? '下载' : '打包下载 (.zip)'}
            </button>
            <button
              onClick={() => void handleBatchChmod()}
              disabled={batchBusy}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-slate-200/80 dark:bg-slate-800 hover:bg-slate-300 dark:hover:bg-slate-700 text-slate-700 dark:text-slate-200 cursor-pointer"
            >
              <Shield className="w-3 h-3" /> 批量改权限
            </button>
            <button
              onClick={() => void handleBatchDelete()}
              disabled={batchBusy}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-rose-500/15 hover:bg-rose-500/25 text-rose-500 font-medium cursor-pointer"
            >
              <Trash2 className="w-3 h-3" /> 批量删除
            </button>
            <button
              onClick={() => {
                setSelectedPaths(new Set());
                setSelectMode(false);
              }}
              title="取消选择"
              className="p-1 rounded hover:bg-slate-200 dark:hover:bg-slate-800 text-slate-500 cursor-pointer"
            >
              <X className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>
      )}

      {error && (
        <div className="px-3 py-1 bg-rose-500/10 text-rose-400 border-b border-rose-500/20 text-[11px]">{error}</div>
      )}

      {/* File Table */}
      <div className="flex-1 min-h-0 overflow-y-auto select-none">
        <table className={`sftp-entries w-full text-left border-collapse ${showCheckboxes ? 'sftp-selecting' : ''}`}>
          <thead className="sticky top-0 bg-slate-100/95 dark:bg-slate-900/95 text-[11px] text-slate-500 border-b border-slate-200 dark:border-slate-800 z-10">
            <tr>
              {showCheckboxes && (
                <th className="py-1.5 pl-3 pr-1 w-8">
                  <input
                    type="checkbox"
                    checked={allSelected}
                    ref={(el) => {
                      if (el) el.indeterminate = selectedPaths.size > 0 && !allSelected;
                    }}
                    onChange={toggleAll}
                    className="accent-sky-500 cursor-pointer align-middle"
                    title="全选 / 取消全选"
                  />
                </th>
              )}
              <th className="py-1.5 px-2 font-medium">名称</th>
              <th className="py-1.5 px-2 font-medium w-24">大小</th>
              <th className="py-1.5 px-2 font-medium w-16">权限</th>
              <th className="py-1.5 px-2 font-medium w-36 hidden sm:table-cell">修改时间</th>
              <th className="py-1.5 px-3 font-medium w-36 text-right">操作</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 dark:divide-slate-800/60">
            {entries.map((e, idx) => {
              const selected = selectedPaths.has(e.path);
              const isImg = isImageEntry(e);
              const isBin = isBinaryEntry(e);
              const isSvg = !e.is_dir && fileExt(e.name) === 'svg';
              return (
                <tr
                  key={e.path}
                  onPointerDown={(event) => {
                    held.current = false;
                    clearTimeout(touchTimer.current);
                    if (
                      !compact ||
                      event.pointerType === 'mouse' ||
                      (event.target as Element).closest('a,input,button')
                    )
                      return;
                    touchTimer.current = window.setTimeout(() => {
                      held.current = true;
                      setSelectMode(true);
                      toggleOne(e.path, idx);
                    }, 450);
                  }}
                  onPointerCancel={() => clearTimeout(touchTimer.current)}
                  onPointerUp={() => clearTimeout(touchTimer.current)}
                  onPointerLeave={() => clearTimeout(touchTimer.current)}
                  onClick={(ev) => {
                    if (held.current) {
                      held.current = false;
                      return;
                    }
                    if (!compact) handleRowClick(ev, e, idx);
                    else if (selectMode || selectedPaths.size > 0) toggleOne(e.path, idx);
                    else openEntry(e);
                  }}
                  onDoubleClick={() => {
                    if (!compact) openEntry(e);
                  }}
                  className={`group cursor-pointer transition-colors ${
                    selected ? 'bg-sky-500/15 hover:bg-sky-500/20' : 'hover:bg-slate-100/80 dark:hover:bg-slate-800/40'
                  }`}
                >
                  {showCheckboxes && (
                    <td
                      className="py-1.5 pl-3 pr-1"
                      onClick={(ev) => {
                        ev.stopPropagation();
                        toggleOne(e.path, idx);
                      }}
                    >
                      <input
                        type="checkbox"
                        checked={selected}
                        onChange={() => {}}
                        className="accent-sky-500 cursor-pointer align-middle"
                      />
                    </td>
                  )}
                  <td className="py-1.5 px-2">
                    <div className="flex items-center gap-2 min-w-0">
                      {e.is_dir ? (
                        <Folder className="w-4 h-4 text-amber-400 shrink-0" />
                      ) : isImg ? (
                        <ImageIcon className="w-4 h-4 text-emerald-400 shrink-0" />
                      ) : isBin ? (
                        <FileArchive className="w-4 h-4 text-violet-400 shrink-0" />
                      ) : (
                        <FileText className="w-4 h-4 text-slate-400 shrink-0" />
                      )}
                      <span className="truncate font-mono text-slate-800 dark:text-slate-200">{e.name}</span>
                    </div>
                  </td>
                  <td className="py-1.5 px-2 font-mono text-slate-500">{e.is_dir ? '-' : formatSize(e.size)}</td>
                  <td className="py-1.5 px-2 font-mono text-slate-500">{e.perm_octal}</td>
                  <td className="py-1.5 px-2 font-mono text-slate-500 hidden sm:table-cell">
                    {new Date(e.mod_time * 1000).toLocaleString()}
                  </td>
                  <td className="file-action-cell py-1.5 px-3 text-right">
                    <button
                      className="file-action-toggle"
                      aria-label={'更多操作 ' + e.name}
                      aria-expanded={actionsFor === e.path}
                      onClick={(ev) => {
                        ev.stopPropagation();
                        setActionsFor(actionsFor === e.path ? null : e.path);
                      }}
                    >
                      <Ellipsis size={19} />
                    </button>
                    <div className="file-actions inline-flex items-center gap-1 opacity-75 group-hover:opacity-100">
                      {!e.is_dir && isImg && (
                        <button
                          onClick={(ev) => {
                            ev.stopPropagation();
                            openEntry(e);
                          }}
                          title="预览图片"
                          className="p-1 rounded hover:bg-emerald-500/20 text-emerald-500 cursor-pointer"
                        >
                          <Eye className="w-3.5 h-3.5" />
                        </button>
                      )}
                      {!e.is_dir && (!isImg || isSvg) && !isBin && (
                        <button
                          onClick={(ev) => {
                            ev.stopPropagation();
                            onEditFile(hostId, hostAlias || '', e.path);
                          }}
                          title="在线编辑 (CodeMirror)"
                          className="p-1 rounded hover:bg-sky-500/20 text-sky-500 cursor-pointer"
                        >
                          <Pencil className="w-3.5 h-3.5" />
                        </button>
                      )}
                      {!e.is_dir && (
                        <a
                          href={api.sftpDownloadUrl(hostId, e.path)}
                          onClick={(ev) => ev.stopPropagation()}
                          title="下载"
                          className="p-1 rounded hover:bg-emerald-500/20 text-emerald-500"
                        >
                          <Download className="w-3.5 h-3.5" />
                        </a>
                      )}
                      <button
                        onClick={(ev) => {
                          ev.stopPropagation();
                          void handleChmod(e);
                        }}
                        title="修改权限"
                        className="p-1 rounded hover:bg-slate-200 dark:hover:bg-slate-700 text-slate-400 cursor-pointer"
                      >
                        <Shield className="w-3.5 h-3.5" />
                      </button>
                      <button
                        onClick={(ev) => {
                          ev.stopPropagation();
                          void handleRename(e);
                        }}
                        title="重命名"
                        className="p-1 rounded hover:bg-slate-200 dark:hover:bg-slate-700 text-slate-400 cursor-pointer"
                      >
                        Aa
                      </button>
                      <button
                        onClick={(ev) => {
                          ev.stopPropagation();
                          void handleDelete(e);
                        }}
                        title="删除"
                        className="p-1 rounded hover:bg-rose-500/20 text-rose-400 cursor-pointer"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    </div>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      {dragOver && (
        <div className="absolute inset-0 bg-sky-500/15 backdrop-blur-[1px] flex items-center justify-center pointer-events-none">
          <div className="rounded-xl bg-slate-900/90 text-sky-300 px-4 py-2 text-sm font-medium border border-sky-500/40">
            松开鼠标即可上传到 {curPath || '~'}
          </div>
        </div>
      )}
    </div>
  );
};
