import React, { useEffect, useState } from 'react';
import {
  X,
  ZoomIn,
  ZoomOut,
  RotateCcw,
  RotateCw,
  Maximize2,
  Download,
  ChevronLeft,
  ChevronRight,
  FileCode2,
  Loader2,
  AlertCircle,
} from 'lucide-react';
import { api } from '../api';
import type { FileEntry } from '../types';

interface Props {
  hostId: string;
  hostAlias: string;
  images: FileEntry[];
  initialIndex: number;
  onClose: () => void;
  onOpenAsText?: (filePath: string) => void;
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export const ImagePreviewModal: React.FC<Props> = ({
  hostId,
  hostAlias,
  images,
  initialIndex,
  onClose,
  onOpenAsText,
}) => {
  const [idx, setIdx] = useState(Math.max(0, Math.min(initialIndex, images.length - 1)));
  const [scale, setScale] = useState(1);
  const [rotation, setRotation] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [naturalSize, setNaturalSize] = useState<{ w: number; h: number } | null>(null);

  const current = images[idx];
  const isSvg = current?.name.toLowerCase().endsWith('.svg');

  const resetTransform = () => {
    setScale(1);
    setRotation(0);
  };

  const goPrev = () => {
    if (images.length <= 1) return;
    setIdx((i) => (i - 1 + images.length) % images.length);
  };

  const goNext = () => {
    if (images.length <= 1) return;
    setIdx((i) => (i + 1) % images.length);
  };

  useEffect(() => {
    resetTransform();
    setLoading(true);
    setError(false);
    setNaturalSize(null);
  }, [idx, current?.path]);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
      else if (e.key === 'ArrowLeft') goPrev();
      else if (e.key === 'ArrowRight') goNext();
      else if (e.key === '+' || e.key === '=') setScale((s) => Math.min(5, +(s + 0.25).toFixed(2)));
      else if (e.key === '-') setScale((s) => Math.max(0.2, +(s - 0.25).toFixed(2)));
      else if (e.key === '0') resetTransform();
      else if (e.key.toLowerCase() === 'r') setRotation((r) => (r + 90) % 360);
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [images.length]);

  if (!current) return null;

  const previewSrc = api.sftpPreviewUrl(hostId, current.path);
  const downloadHref = api.sftpDownloadUrl(hostId, current.path);

  return (
    <div
      className="fixed inset-0 z-50 flex flex-col bg-slate-950/90 backdrop-blur-md select-none"
      onClick={onClose}
    >
      {/* Top Toolbar */}
      <div
        className="h-12 shrink-0 flex items-center justify-between gap-3 px-4 border-b border-slate-800 bg-slate-900/90 text-xs text-slate-200"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center gap-2 min-w-0">
          <span className="font-semibold text-sky-400 shrink-0">{hostAlias}</span>
          <span className="font-mono text-slate-300 truncate" title={current.path}>
            {current.path}
          </span>
          {images.length > 1 && (
            <span className="px-1.5 py-0.5 rounded bg-slate-800 text-slate-400 shrink-0">
              {idx + 1} / {images.length}
            </span>
          )}
          <span className="hidden sm:inline text-slate-500 shrink-0">
            {formatBytes(current.size)}
            {naturalSize ? ` · ${naturalSize.w}×${naturalSize.h}` : ''}
          </span>
        </div>

        <div className="flex items-center gap-1 shrink-0">
          <button
            onClick={() => setScale((s) => Math.max(0.2, +(s - 0.25).toFixed(2)))}
            title="缩小 (-)"
            className="p-1.5 rounded-lg hover:bg-slate-800 cursor-pointer"
          >
            <ZoomOut className="w-4 h-4" />
          </button>
          <span className="w-11 text-center font-mono text-[11px] text-slate-400">{Math.round(scale * 100)}%</span>
          <button
            onClick={() => setScale((s) => Math.min(5, +(s + 0.25).toFixed(2)))}
            title="放大 (+)"
            className="p-1.5 rounded-lg hover:bg-slate-800 cursor-pointer"
          >
            <ZoomIn className="w-4 h-4" />
          </button>
          <button onClick={resetTransform} title="重置比例 (0)" className="p-1.5 rounded-lg hover:bg-slate-800 cursor-pointer">
            <Maximize2 className="w-4 h-4" />
          </button>
          <button
            onClick={() => setRotation((r) => (r - 90 + 360) % 360)}
            title="向左旋转"
            className="p-1.5 rounded-lg hover:bg-slate-800 cursor-pointer"
          >
            <RotateCcw className="w-4 h-4" />
          </button>
          <button
            onClick={() => setRotation((r) => (r + 90) % 360)}
            title="向右旋转 (R)"
            className="p-1.5 rounded-lg hover:bg-slate-800 cursor-pointer"
          >
            <RotateCw className="w-4 h-4" />
          </button>

          {isSvg && onOpenAsText && (
            <button
              onClick={() => {
                onClose();
                onOpenAsText(current.path);
              }}
              title="用代码编辑器打开 SVG"
              className="inline-flex items-center gap-1 px-2.5 py-1.5 ml-1 rounded-lg bg-slate-800 hover:bg-slate-700 text-sky-400 cursor-pointer"
            >
              <FileCode2 className="w-3.5 h-3.5" /> 编辑源码
            </button>
          )}

          <a
            href={downloadHref}
            title="下载原图"
            className="inline-flex items-center gap-1 px-2.5 py-1.5 ml-1 rounded-lg bg-sky-500/20 hover:bg-sky-500/30 text-sky-300"
          >
            <Download className="w-3.5 h-3.5" /> 下载
          </a>

          <button onClick={onClose} title="关闭 (Esc)" className="p-1.5 ml-1 rounded-lg hover:bg-slate-800 text-slate-400 cursor-pointer">
            <X className="w-4 h-4" />
          </button>
        </div>
      </div>

      {/* Main Viewport */}
      <div
        className="flex-1 min-h-0 relative flex items-center justify-center overflow-hidden p-6"
        onClick={(e) => e.stopPropagation()}
        onWheel={(e) => {
          e.preventDefault();
          const delta = e.deltaY < 0 ? 0.15 : -0.15;
          setScale((s) => Math.max(0.2, Math.min(5, +(s + delta).toFixed(2))));
        }}
      >
        {images.length > 1 && (
          <button
            onClick={goPrev}
            title="上一张 (←)"
            className="absolute left-4 z-10 p-2.5 rounded-full bg-slate-900/80 border border-slate-700 text-slate-200 hover:bg-slate-800 cursor-pointer"
          >
            <ChevronLeft className="w-5 h-5" />
          </button>
        )}

        {loading && !error && (
          <div className="absolute inset-0 flex items-center justify-center pointer-events-none">
            <Loader2 className="w-8 h-8 animate-spin text-sky-400" />
          </div>
        )}

        {error ? (
          <div className="flex flex-col items-center gap-2 text-slate-400 text-sm">
            <AlertCircle className="w-8 h-8 text-rose-400" />
            <span>无法预览该图片（可能文件损坏或超过 25MB 限制）</span>
            <a href={downloadHref} className="text-sky-400 hover:underline text-xs">
              点击直接下载到本地查看
            </a>
          </div>
        ) : (
          <div
            className="rounded-lg shadow-2xl overflow-hidden"
            style={{
              backgroundImage:
                'linear-gradient(45deg, #1e293b 25%, transparent 25%), linear-gradient(-45deg, #1e293b 25%, transparent 25%), linear-gradient(45deg, transparent 75%, #1e293b 75%), linear-gradient(-45deg, transparent 75%, #1e293b 75%)',
              backgroundSize: '16px 16px',
              backgroundPosition: '0 0, 0 8px, 8px -8px, -8px 0px',
              backgroundColor: '#0f172a',
            }}
          >
            <img
              key={previewSrc}
              src={previewSrc}
              alt={current.name}
              draggable={false}
              onLoad={(e) => {
                setLoading(false);
                setNaturalSize({
                  w: e.currentTarget.naturalWidth,
                  h: e.currentTarget.naturalHeight,
                });
              }}
              onError={() => {
                setLoading(false);
                setError(true);
              }}
              style={{
                transform: `scale(${scale}) rotate(${rotation}deg)`,
                transition: 'transform 120ms ease-out',
                maxWidth: '85vw',
                maxHeight: '78vh',
              }}
              className={`block object-contain ${loading ? 'opacity-0' : 'opacity-100'}`}
            />
          </div>
        )}

        {images.length > 1 && (
          <button
            onClick={goNext}
            title="下一张 (→)"
            className="absolute right-4 z-10 p-2.5 rounded-full bg-slate-900/80 border border-slate-700 text-slate-200 hover:bg-slate-800 cursor-pointer"
          >
            <ChevronRight className="w-5 h-5" />
          </button>
        )}
      </div>
    </div>
  );
};
