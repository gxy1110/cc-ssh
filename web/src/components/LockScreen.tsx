import React, { useState } from 'react';
import { ShieldCheck, Lock, Terminal, KeyRound, Loader2 } from 'lucide-react';
import { api } from '../api';
import type { AuthStatus } from '../types';

interface Props {
  status: AuthStatus;
  onAuthenticated: () => void;
}

export const LockScreen: React.FC<Props> = ({ status, onAuthenticated }) => {
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const isSetup = !status.initialized;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    if (isSetup) {
      if (password.length < 6) {
        setError('主密码至少需要 6 位字符');
        return;
      }
      if (password !== confirm) {
        setError('两次输入的主密码不一致');
        return;
      }
    }
    setLoading(true);
    try {
      if (isSetup) {
        await api.setup(password);
      } else {
        await api.login(password);
      }
      onAuthenticated();
    } catch (err) {
      setError(err instanceof Error ? err.message : '验证失败');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="min-h-screen w-full flex items-center justify-center bg-gradient-to-br from-slate-950 via-slate-900 to-slate-950 px-4">
      <div className="w-full max-w-md rounded-2xl border border-slate-800 bg-slate-900/80 backdrop-blur-xl p-8 shadow-2xl">
        <div className="flex items-center gap-3 mb-6">
          <div className="h-11 w-11 rounded-xl bg-sky-500/15 border border-sky-500/30 flex items-center justify-center text-sky-400">
            <Terminal className="w-6 h-6" />
          </div>
          <div>
            <h1 className="text-xl font-semibold text-white tracking-tight">cc-ssh</h1>
            <p className="text-xs text-slate-400">加密 SSH 终端 & 零凭证暴露 MCP 网关</p>
          </div>
        </div>

        <div className="mb-6 rounded-xl bg-slate-950/70 border border-slate-800/80 p-3.5 text-xs text-slate-400 leading-relaxed flex gap-2.5">
          <ShieldCheck className="w-4 h-4 text-emerald-400 shrink-0 mt-0.5" />
          <div>
            {isSetup
              ? '首次启动：请设置主密码以初始化 AES-256-GCM 加密凭证库。服务器地址、账号、密码和私钥均以密文落盘，永不向 AI 暴露。'
              : status.unlocked
                ? '加密库当前处于已解锁状态（机器密钥托管），请输入主密码进入 WebUI 控制台。'
                : '加密库当前处于锁定状态，请输入主密码解锁并启动 SSH 与 MCP 服务。'}
          </div>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label className="block text-xs font-medium text-slate-300 mb-1.5">
              {isSetup ? '设置主密码' : '主密码'}
            </label>
            <div className="relative">
              <KeyRound className="w-4 h-4 text-slate-500 absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                type="password"
                autoFocus
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="至少 6 位高强度主密码"
                className="w-full rounded-lg bg-slate-950 border border-slate-700 pl-9 pr-3 py-2.5 text-sm text-white placeholder-slate-500 focus:outline-none focus:border-sky-500 focus:ring-1 focus:ring-sky-500"
              />
            </div>
          </div>

          {isSetup && (
            <div>
              <label className="block text-xs font-medium text-slate-300 mb-1.5">确认主密码</label>
              <div className="relative">
                <Lock className="w-4 h-4 text-slate-500 absolute left-3 top-1/2 -translate-y-1/2" />
                <input
                  type="password"
                  required
                  value={confirm}
                  onChange={(e) => setConfirm(e.target.value)}
                  placeholder="再次输入主密码"
                  className="w-full rounded-lg bg-slate-950 border border-slate-700 pl-9 pr-3 py-2.5 text-sm text-white placeholder-slate-500 focus:outline-none focus:border-sky-500 focus:ring-1 focus:ring-sky-500"
                />
              </div>
            </div>
          )}

          {error && (
            <div className="rounded-lg bg-rose-500/10 border border-rose-500/30 px-3 py-2 text-xs text-rose-300">
              {error}
            </div>
          )}

          <button
            type="submit"
            disabled={loading}
            className="w-full flex items-center justify-center gap-2 rounded-lg bg-sky-500 hover:bg-sky-400 disabled:opacity-60 text-slate-950 font-semibold py-2.5 text-sm transition cursor-pointer"
          >
            {loading && <Loader2 className="w-4 h-4 animate-spin" />}
            {isSetup ? '初始化加密库并进入' : '解锁进入控制台'}
          </button>
        </form>

        <div className="mt-6 flex items-center justify-between text-[11px] text-slate-500">
          <span>AES-256-GCM · Argon2id</span>
          <span>v{status.version}</span>
        </div>
      </div>
    </div>
  );
};
