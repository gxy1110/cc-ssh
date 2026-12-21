import React, { useEffect, useRef, useState } from 'react';
import { X, Download, Upload, Lock, ShieldCheck, KeyRound, Sun, Moon, Users, Plus, Trash2, LogOut } from 'lucide-react';
import { api } from '../api';
import type { AuthStatus, UserInfo } from '../types';

interface Props {
  status: AuthStatus;
  dark: boolean;
  onToggleDark: () => void;
  onStatusRefresh: () => void;
  onLocked: () => void;
  onDataImported: () => void;
  onClose: () => void;
}

export const SettingsModal: React.FC<Props> = ({
  status,
  dark,
  onToggleDark,
  onStatusRefresh,
  onLocked,
  onDataImported,
  onClose,
}) => {
  const [autoUnlock, setAutoUnlock] = useState(status.auto_unlock_enabled);
  const [exportPwd, setExportPwd] = useState('');
  const [importPwd, setImportPwd] = useState('');
  const [importMode, setImportMode] = useState<'merge' | 'replace'>('merge');
  const [oldPwd, setOldPwd] = useState('');
  const [newPwd, setNewPwd] = useState('');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);

  const isAdmin = !status.user || status.user.role === 'admin';
  const [users, setUsers] = useState<UserInfo[]>([]);
  const [newUsername, setNewUsername] = useState('');
  const [newUserPwd, setNewUserPwd] = useState('');
  const [newUserRole, setNewUserRole] = useState<'user' | 'admin'>('user');

  const refreshUsers = async () => {
    if (!isAdmin) return;
    try {
      const res = await api.listUsers();
      setUsers(res.users);
    } catch {
      // ignore
    }
  };

  useEffect(() => {
    void refreshUsers();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [isAdmin]);

  const handleCreateUser = async (e: React.FormEvent) => {
    e.preventDefault();
    setMsg(null);
    try {
      await api.createUser(newUsername.trim(), newUserPwd, newUserRole);
      setNewUsername('');
      setNewUserPwd('');
      setNewUserRole('user');
      await refreshUsers();
      onStatusRefresh();
      setMsg({ ok: true, text: '已创建隔离用户账号' });
    } catch (err) {
      setMsg({ ok: false, text: err instanceof Error ? err.message : '创建用户失败' });
    }
  };

  const handleDeleteUser = async (u: UserInfo) => {
    if (!window.confirm(`确认删除用户 "${u.username}" 及其全部隔离主机、片段、Token 和审计记录？`)) return;
    setMsg(null);
    try {
      await api.deleteUser(u.id);
      await refreshUsers();
      onStatusRefresh();
      setMsg({ ok: true, text: `已删除用户 ${u.username}` });
    } catch (err) {
      setMsg({ ok: false, text: err instanceof Error ? err.message : '删除失败' });
    }
  };

  const handleResetUserPwd = async (u: UserInfo) => {
    const pwd = window.prompt(`为用户 "${u.username}" 设置新密码（≥6位）`);
    if (!pwd) return;
    setMsg(null);
    try {
      await api.resetUserPassword(u.id, pwd);
      setMsg({ ok: true, text: `已重置用户 ${u.username} 的密码并下线其旧会话` });
    } catch (err) {
      setMsg({ ok: false, text: err instanceof Error ? err.message : '重置失败' });
    }
  };

  const handleToggleAutoUnlock = async () => {
    setMsg(null);
    try {
      const res = await api.setAutoUnlock(!autoUnlock);
      setAutoUnlock(res.auto_unlock_enabled);
      onStatusRefresh();
      setMsg({
        ok: true,
        text: res.auto_unlock_enabled
          ? '已启用本机机器密钥自动解锁（pm2 / Docker 重启后 MCP 自动可用）'
          : '已关闭自动解锁（重启后需手动输入主密码解锁）',
      });
    } catch (err) {
      setMsg({ ok: false, text: err instanceof Error ? err.message : '设置失败' });
    }
  };

  const handleExport = async () => {
    setMsg(null);
    if (exportPwd.length < 6) {
      setMsg({ ok: false, text: '请设置至少 6 位的备份加密密码' });
      return;
    }
    try {
      const blob = await api.exportBackup(exportPwd);
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `cc-ssh-backup-${new Date().toISOString().slice(0, 10)}.ccssh`;
      a.click();
      URL.revokeObjectURL(url);
      setExportPwd('');
      setMsg({ ok: true, text: '加密备份文件 .ccssh 已导出，可在 Windows / Android / iStoreOS 任意一端恢复' });
    } catch (err) {
      setMsg({ ok: false, text: err instanceof Error ? err.message : '导出失败' });
    }
  };

  const handleImportFile = async (file: File) => {
    setMsg(null);
    if (!importPwd) {
      setMsg({ ok: false, text: '请先输入备份文件的解密密码' });
      return;
    }
    try {
      const text = await file.text();
      const bundle = JSON.parse(text);
      const res = await api.importBackup(bundle, importPwd, importMode);
      setImportPwd('');
      onDataImported();
      setMsg({
        ok: true,
        text: `恢复成功：导入 ${res.hosts_imported} 台主机、${res.snippets_imported} 条命令片段`,
      });
    } catch (err) {
      setMsg({ ok: false, text: err instanceof Error ? err.message : '导入失败（请检查密码或文件格式）' });
    }
  };

  const handleChangePwd = async (e: React.FormEvent) => {
    e.preventDefault();
    setMsg(null);
    try {
      await api.changePassword(oldPwd, newPwd);
      setOldPwd('');
      setNewPwd('');
      setMsg({ ok: true, text: '主密码修改成功' });
    } catch (err) {
      setMsg({ ok: false, text: err instanceof Error ? err.message : '修改失败' });
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm p-4">
      <div className="w-full max-w-xl max-h-[90vh] flex flex-col rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 shadow-2xl overflow-hidden">
        <div className="flex items-center justify-between px-5 py-3.5 border-b border-slate-200 dark:border-slate-800">
          <h2 className="text-base font-semibold text-slate-900 dark:text-white">安全设置 & 加密备份</h2>
          <button onClick={onClose} className="p-1.5 rounded-lg text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer">
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="overflow-y-auto p-5 space-y-5 text-xs">
          {msg && (
            <div
              className={`rounded-xl px-3.5 py-2.5 border ${
                msg.ok
                  ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-600 dark:text-emerald-300'
                  : 'bg-rose-500/10 border-rose-500/30 text-rose-500 dark:text-rose-300'
              }`}
            >
              {msg.text}
            </div>
          )}

          {/* Current Account */}
          {status.user && (
            <div className="flex items-center justify-between gap-3 rounded-xl border border-slate-200 dark:border-slate-800 p-3.5">
              <div>
                <div className="font-semibold text-slate-800 dark:text-slate-100 flex items-center gap-2">
                  <span>当前账号：{status.user.username}</span>
                  <span className="px-1.5 py-0.5 rounded bg-sky-500/15 text-sky-600 dark:text-sky-400 text-[10px]">
                    {status.user.role === 'admin' ? '管理员' : '普通用户'}
                  </span>
                </div>
                <div className="text-[11px] text-slate-500">你的主机、命令片段、MCP Token、终端会话与审计日志与其他用户完全隔离</div>
              </div>
              <button
                onClick={async () => {
                  await api.logout();
                  onLocked();
                }}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 text-slate-700 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-slate-800 shrink-0 cursor-pointer"
              >
                <LogOut className="w-3.5 h-3.5" /> 退出登录
              </button>
            </div>
          )}

          {/* Theme & Vault Lock */}
          <div className="flex items-center justify-between gap-3 rounded-xl border border-slate-200 dark:border-slate-800 p-3.5">
            <div>
              <div className="font-semibold text-slate-800 dark:text-slate-100">外观主题</div>
              <div className="text-[11px] text-slate-500">切换暗色 / 亮色界面（同步终端与编辑器配色）</div>
            </div>
            <button
              onClick={onToggleDark}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-slate-300 dark:border-slate-700 text-slate-700 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
            >
              {dark ? <Sun className="w-3.5 h-3.5 text-amber-400" /> : <Moon className="w-3.5 h-3.5 text-sky-500" />}
              {dark ? '切换亮色' : '切换暗色'}
            </button>
          </div>

          {/* Unattended Auto-Unlock (Admin only) */}
          {isAdmin && (
            <div className="flex items-center justify-between gap-3 rounded-xl border border-slate-200 dark:border-slate-800 p-3.5">
              <div className="flex items-start gap-2.5">
                <ShieldCheck className="w-4 h-4 text-emerald-500 shrink-0 mt-0.5" />
                <div>
                  <div className="font-semibold text-slate-800 dark:text-slate-100">绑定机器密钥自动解锁（iStoreOS / Linux 推荐）</div>
                  <div className="text-[11px] text-slate-500">
                    开启后将在数据目录生成 0600 权限机器密钥；设备或 pm2 重启后自动解锁加密库，保证局域网 MCP 持续可用。
                  </div>
                </div>
              </div>
              <button
                onClick={handleToggleAutoUnlock}
                className={`px-3 py-1.5 rounded-lg font-semibold shrink-0 cursor-pointer ${
                  autoUnlock
                    ? 'bg-emerald-500/20 text-emerald-500 border border-emerald-500/40'
                    : 'bg-slate-200 dark:bg-slate-800 text-slate-600 dark:text-slate-300'
                }`}
              >
                {autoUnlock ? '已启用' : '未启用'}
              </button>
            </div>
          )}

          {/* Multi-User Management (Admin only) */}
          {isAdmin && (
            <div className="rounded-xl border border-slate-200 dark:border-slate-800 p-4 space-y-3">
              <div className="font-semibold text-slate-800 dark:text-slate-100 flex items-center gap-1.5">
                <Users className="w-3.5 h-3.5 text-sky-500" /> 多用户与数据隔离管理 ({users.length})
              </div>
              <div className="space-y-1.5">
                {users.map((u) => (
                  <div
                    key={u.id}
                    className="flex items-center justify-between gap-2 rounded-lg bg-slate-50 dark:bg-slate-950/70 border border-slate-200/80 dark:border-slate-800 px-3 py-2"
                  >
                    <div className="min-w-0">
                      <div className="flex items-center gap-1.5 font-medium text-slate-800 dark:text-slate-100">
                        <span className="truncate">{u.username}</span>
                        <span className="px-1.5 py-0.2 rounded bg-sky-500/15 text-sky-600 dark:text-sky-400 text-[10px]">
                          {u.role === 'admin' ? '管理员' : '用户'}
                        </span>
                        {status.user?.id === u.id && <span className="text-[10px] text-emerald-500">(当前)</span>}
                      </div>
                      <div className="text-[11px] text-slate-500">
                        主机 {u.host_count ?? 0} 台 · MCP Token {u.token_count ?? 0} 个
                      </div>
                    </div>
                    <div className="flex items-center gap-1 shrink-0">
                      <button
                        type="button"
                        onClick={() => void handleResetUserPwd(u)}
                        className="px-2 py-1 rounded border border-slate-300 dark:border-slate-700 text-[11px] hover:bg-slate-200 dark:hover:bg-slate-800 cursor-pointer"
                      >
                        重置密码
                      </button>
                      {status.user?.id !== u.id && (
                        <button
                          type="button"
                          onClick={() => void handleDeleteUser(u)}
                          title="删除用户"
                          className="p-1.5 rounded text-rose-500 hover:bg-rose-500/15 cursor-pointer"
                        >
                          <Trash2 className="w-3.5 h-3.5" />
                        </button>
                      )}
                    </div>
                  </div>
                ))}
              </div>
              <form onSubmit={handleCreateUser} className="grid grid-cols-1 sm:grid-cols-12 gap-2 pt-1">
                <input
                  required
                  value={newUsername}
                  onChange={(e) => setNewUsername(e.target.value)}
                  placeholder="新用户名（字母/数字）"
                  className="sm:col-span-4 rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-slate-900 dark:text-white"
                />
                <input
                  type="password"
                  required
                  value={newUserPwd}
                  onChange={(e) => setNewUserPwd(e.target.value)}
                  placeholder="初始密码（≥6位）"
                  className="sm:col-span-4 rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-slate-900 dark:text-white"
                />
                <select
                  value={newUserRole}
                  onChange={(e) => setNewUserRole(e.target.value as 'user' | 'admin')}
                  className="sm:col-span-2 rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2 py-1.5 text-slate-900 dark:text-white"
                >
                  <option value="user">用户</option>
                  <option value="admin">管理员</option>
                </select>
                <button
                  type="submit"
                  className="sm:col-span-2 inline-flex items-center justify-center gap-1 px-2.5 py-1.5 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold cursor-pointer"
                >
                  <Plus className="w-3.5 h-3.5" /> 添加
                </button>
              </form>
            </div>
          )}

          {/* Encrypted Backup Export / Import */}
          <div className="rounded-xl border border-slate-200 dark:border-slate-800 p-4 space-y-4">
            <div className="font-semibold text-slate-800 dark:text-slate-100">跨设备加密备份与恢复（.ccssh）</div>
            <div className="space-y-2">
              <div className="text-[11px] text-slate-500">导出所有主机（含跳板机关系）与命令片段为 AES-256-GCM 加密文件：</div>
              <div className="flex gap-2">
                <input
                  type="password"
                  value={exportPwd}
                  onChange={(e) => setExportPwd(e.target.value)}
                  placeholder="设置备份文件加密密码（≥6位）"
                  className="flex-1 rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-1.5 text-slate-900 dark:text-white"
                />
                <button
                  onClick={handleExport}
                  className="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold cursor-pointer"
                >
                  <Download className="w-3.5 h-3.5" /> 导出备份
                </button>
              </div>
            </div>

            <div className="border-t border-slate-200 dark:border-slate-800 pt-3 space-y-2">
              <div className="text-[11px] text-slate-500">从其他设备（Windows / Android / iStoreOS）导入加密备份恢复：</div>
              <div className="flex flex-wrap gap-2">
                <input
                  type="password"
                  value={importPwd}
                  onChange={(e) => setImportPwd(e.target.value)}
                  placeholder="输入备份文件解密密码"
                  className="flex-1 min-w-[160px] rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-1.5 text-slate-900 dark:text-white"
                />
                <select
                  value={importMode}
                  onChange={(e) => setImportMode(e.target.value as 'merge' | 'replace')}
                  className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-1.5 text-slate-900 dark:text-white"
                >
                  <option value="merge">按别名合并</option>
                  <option value="replace">清空并覆盖</option>
                </select>
                <button
                  onClick={() => fileRef.current?.click()}
                  className="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-lg border border-sky-500/50 text-sky-600 dark:text-sky-400 hover:bg-sky-500/10 font-semibold cursor-pointer"
                >
                  <Upload className="w-3.5 h-3.5" /> 选择 .ccssh 恢复
                </button>
                <input
                  ref={fileRef}
                  type="file"
                  accept=".ccssh,.json"
                  className="hidden"
                  onChange={(e) => {
                    const f = e.target.files?.[0];
                    if (f) void handleImportFile(f);
                    e.target.value = '';
                  }}
                />
              </div>
            </div>
          </div>

          {/* Change Master Password */}
          <form onSubmit={handleChangePwd} className="rounded-xl border border-slate-200 dark:border-slate-800 p-4 space-y-2.5">
            <div className="font-semibold text-slate-800 dark:text-slate-100 flex items-center gap-1.5">
              <KeyRound className="w-3.5 h-3.5 text-amber-500" /> 修改主密码
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
              <input
                type="password"
                required
                value={oldPwd}
                onChange={(e) => setOldPwd(e.target.value)}
                placeholder="当前主密码"
                className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-1.5 text-slate-900 dark:text-white"
              />
              <input
                type="password"
                required
                value={newPwd}
                onChange={(e) => setNewPwd(e.target.value)}
                placeholder="新主密码（≥6位）"
                className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-1.5 text-slate-900 dark:text-white"
              />
            </div>
            <div className="flex justify-end">
              <button
                type="submit"
                className="px-3 py-1.5 rounded-lg bg-slate-200 dark:bg-slate-800 hover:bg-slate-300 dark:hover:bg-slate-700 font-medium text-slate-800 dark:text-slate-100 cursor-pointer"
              >
                更新主密码
              </button>
            </div>
          </form>

          {/* Immediate Vault Lock (Admin only) */}
          <div className="flex items-center justify-between pt-1">
            <span className="text-[11px] text-slate-500">cc-ssh v{status.version}</span>
            {isAdmin && (
              <button
                onClick={async () => {
                  await api.lock();
                  onLocked();
                }}
                className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-rose-500/15 hover:bg-rose-500/25 text-rose-500 font-semibold cursor-pointer"
              >
                <Lock className="w-3.5 h-3.5" /> 立即锁定加密库并断开所有连接
              </button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
};
