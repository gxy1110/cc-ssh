import React, { useEffect, useState } from 'react';
import { Code2, Plus, Play, Radio, Trash2, Pencil } from 'lucide-react';
import { api } from '../api';
import type { Snippet } from '../types';

interface Props {
  onSendActive: (command: string) => void;
  onBroadcastAll: (command: string) => void;
}

export const SnippetsPanel: React.FC<Props> = ({ onSendActive, onBroadcastAll }) => {
  const [snippets, setSnippets] = useState<Snippet[]>([]);
  const [editing, setEditing] = useState<Partial<Snippet> | null>(null);
  const [error, setError] = useState('');

  const load = async () => {
    try {
      const res = await api.listSnippets();
      setSnippets(res.snippets);
    } catch (err) {
      setError(err instanceof Error ? err.message : '加载失败');
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!editing) return;
    try {
      await api.saveSnippet(editing);
      setEditing(null);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存失败');
    }
  };

  const handleDelete = async (id: string) => {
    if (!window.confirm('确认删除该命令片段？')) return;
    await api.deleteSnippet(id);
    await load();
  };

  const grouped = snippets.reduce<Record<string, Snippet[]>>((acc, s) => {
    const cat = s.category || 'General';
    (acc[cat] ??= []).push(s);
    return acc;
  }, {});

  return (
    <div className="h-full overflow-y-auto p-6 max-w-5xl mx-auto space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h2 className="text-lg font-semibold text-slate-900 dark:text-white flex items-center gap-2">
            <Code2 className="w-5 h-5 text-sky-500" /> 快捷命令片段库 (Snippets)
          </h2>
          <p className="text-xs text-slate-500 mt-0.5">一键发送到当前激活终端，或同时广播到所有已打开的终端会话</p>
        </div>
        <button
          onClick={() => setEditing({ name: '', category: 'Docker', command: '', description: '' })}
          className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold text-xs cursor-pointer"
        >
          <Plus className="w-4 h-4" /> 新建片段
        </button>
      </div>

      {error && <div className="rounded-lg bg-rose-500/10 border border-rose-500/30 p-3 text-xs text-rose-400">{error}</div>}

      {editing && (
        <form onSubmit={handleSave} className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 space-y-3">
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <input
              required
              value={editing.name ?? ''}
              onChange={(e) => setEditing({ ...editing, name: e.target.value })}
              placeholder="片段名称（如 查看 Docker 容器状态）"
              className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs text-slate-900 dark:text-white"
            />
            <input
              value={editing.category ?? ''}
              onChange={(e) => setEditing({ ...editing, category: e.target.value })}
              placeholder="分类（如 Docker / System / OpenWrt）"
              className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs text-slate-900 dark:text-white"
            />
          </div>
          <textarea
            required
            rows={3}
            value={editing.command ?? ''}
            onChange={(e) => setEditing({ ...editing, command: e.target.value })}
            placeholder="输入 Shell 命令"
            className="w-full font-mono text-xs rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
          />
          <input
            value={editing.description ?? ''}
            onChange={(e) => setEditing({ ...editing, description: e.target.value })}
            placeholder="用途说明（可选）"
            className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs text-slate-900 dark:text-white"
          />
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setEditing(null)}
              className="px-3 py-1.5 rounded-lg text-xs text-slate-500 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
            >
              取消
            </button>
            <button
              type="submit"
              className="px-3.5 py-1.5 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold text-xs cursor-pointer"
            >
              保存片段
            </button>
          </div>
        </form>
      )}

      {Object.keys(grouped).length === 0 ? (
        <div className="rounded-2xl border border-dashed border-slate-300 dark:border-slate-800 p-10 text-center text-xs text-slate-500">
          暂无快捷命令片段，点击右上角「新建片段」开始积累你的运维命令库。
        </div>
      ) : (
        Object.entries(grouped).map(([cat, list]) => (
          <div key={cat} className="space-y-2">
            <div className="text-xs font-semibold uppercase tracking-wider text-slate-500">{cat}</div>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
              {list.map((s) => (
                <div
                  key={s.id}
                  className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-3.5 flex flex-col justify-between gap-2"
                >
                  <div>
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-semibold text-sm text-slate-900 dark:text-white">{s.name}</span>
                      <div className="flex items-center gap-1">
                        <button
                          onClick={() => setEditing(s)}
                          className="p-1 text-slate-400 hover:text-sky-500 cursor-pointer"
                        >
                          <Pencil className="w-3.5 h-3.5" />
                        </button>
                        <button
                          onClick={() => void handleDelete(s.id)}
                          className="p-1 text-slate-400 hover:text-rose-500 cursor-pointer"
                        >
                          <Trash2 className="w-3.5 h-3.5" />
                        </button>
                      </div>
                    </div>
                    {s.description && <p className="text-[11px] text-slate-500 mt-0.5">{s.description}</p>}
                    <pre className="mt-2 rounded-lg bg-slate-100 dark:bg-slate-950 p-2 font-mono text-[11px] text-slate-700 dark:text-sky-300 overflow-x-auto">
                      {s.command}
                    </pre>
                  </div>
                  <div className="flex items-center gap-2 pt-1">
                    <button
                      onClick={() => onSendActive(s.command + '\n')}
                      className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-sky-500/15 hover:bg-sky-500/25 text-sky-600 dark:text-sky-400 text-xs font-medium cursor-pointer"
                    >
                      <Play className="w-3 h-3" /> 发送到当前终端
                    </button>
                    <button
                      onClick={() => onBroadcastAll(s.command + '\n')}
                      className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-violet-500/15 hover:bg-violet-500/25 text-violet-600 dark:text-violet-400 text-xs font-medium cursor-pointer"
                    >
                      <Radio className="w-3 h-3" /> 广播全部终端
                    </button>
                  </div>
                </div>
              ))}
            </div>
          </div>
        ))
      )}
    </div>
  );
};
