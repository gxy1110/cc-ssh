import React, { useState } from 'react';
import { X, Bot, Shield, Loader2, CheckCircle2, AlertCircle } from 'lucide-react';
import { api } from '../api';
import type { HostPublic, SaveHostInput } from '../types';

interface Props {
  host?: HostPublic | null;
  allHosts: HostPublic[];
  onClose: () => void;
  onSaved: (host: HostPublic) => void;
}

export const HostModal: React.FC<Props> = ({ host, allHosts, onClose, onSaved }) => {
  const isEdit = Boolean(host);
  const [alias, setAlias] = useState(host?.alias ?? '');
  const [group, setGroup] = useState(host?.group ?? 'Default');
  const [tagsText, setTagsText] = useState((host?.tags ?? []).join(', '));
  const [description, setDescription] = useState(host?.description ?? '');
  const [aiEnabled, setAiEnabled] = useState(host?.ai_enabled ?? false);

  const [address, setAddress] = useState(host?.address ?? '');
  const [port, setPort] = useState(host?.port ?? 22);
  const [username, setUsername] = useState(host?.username ?? 'root');
  const [authType, setAuthType] = useState<'password' | 'key'>(host?.auth_type ?? 'password');
  const [password, setPassword] = useState('');
  const [privateKey, setPrivateKey] = useState('');
  const [passphrase, setPassphrase] = useState('');

  const [jumpHostId, setJumpHostId] = useState(host?.jump_host_id ?? '');
  const [proxyType, setProxyType] = useState<'' | 'socks5' | 'http'>(host?.proxy_type ?? '');
  const [proxyAddr, setProxyAddr] = useState(host?.proxy_addr ?? '');
  const [proxyUser, setProxyUser] = useState(host?.proxy_user ?? '');
  const [proxyPass, setProxyPass] = useState('');
  const [keepAliveSec, setKeepAliveSec] = useState(host?.keep_alive_sec ?? 30);

  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState(false);
  const [testMsg, setTestMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const [error, setError] = useState('');

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setSaving(true);
    try {
      const payload: SaveHostInput = {
        id: host?.id,
        alias: alias.trim(),
        group: group.trim() || 'Default',
        tags: tagsText
          .split(/[,，]/)
          .map((t) => t.trim())
          .filter(Boolean),
        description: description.trim(),
        ai_enabled: aiEnabled,
        address: address.trim(),
        port: Number(port) || 22,
        username: username.trim(),
        auth_type: authType,
        password,
        update_password: !isEdit || password.length > 0,
        private_key: privateKey,
        update_private_key: !isEdit || privateKey.length > 0,
        passphrase,
        update_passphrase: !isEdit || passphrase.length > 0,
        jump_host_id: jumpHostId,
        proxy_type: proxyType,
        proxy_addr: proxyAddr.trim(),
        proxy_user: proxyUser.trim(),
        proxy_pass: proxyPass,
        update_proxy_pass: !isEdit || proxyPass.length > 0,
        keep_alive_sec: Number(keepAliveSec) || 30,
      };
      const res = await api.saveHost(payload);
      onSaved(res.host);
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存失败');
    } finally {
      setSaving(false);
    }
  };

  const handleTest = async () => {
    if (!host?.id) return;
    setTesting(true);
    setTestMsg(null);
    try {
      const res = await api.testHost(host.id);
      if (res.ok) {
        setTestMsg({ ok: true, text: `连接成功 (${res.latency_ms}ms) · ${res.server_version ?? ''}` });
      } else {
        setTestMsg({ ok: false, text: res.error || '连接失败' });
      }
    } catch (err) {
      setTestMsg({ ok: false, text: err instanceof Error ? err.message : '测试失败' });
    } finally {
      setTesting(false);
    }
  };

  const jumpCandidates = allHosts.filter((h) => h.id !== host?.id);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm p-4">
      <div className="w-full max-w-2xl max-h-[90vh] flex flex-col rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 shadow-2xl overflow-hidden">
        <div className="flex items-center justify-between px-5 py-3.5 border-b border-slate-200 dark:border-slate-800">
          <h2 className="text-base font-semibold text-slate-900 dark:text-white">
            {isEdit ? `编辑主机 · ${host?.alias}` : '新建 SSH 主机'}
          </h2>
          <button onClick={onClose} className="p-1.5 rounded-lg text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer">
            <X className="w-4 h-4" />
          </button>
        </div>

        <form onSubmit={handleSave} className="overflow-y-auto p-5 space-y-5 text-sm">
          {/* Identity & AI Scope */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <div>
              <label className="block text-xs font-medium text-slate-600 dark:text-slate-300 mb-1">
                主机别名 (MCP 唯一标识) *
              </label>
              <input
                required
                value={alias}
                onChange={(e) => setAlias(e.target.value)}
                placeholder="如 istoreos-home / prod-web-01"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white focus:outline-none focus:border-sky-500"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-600 dark:text-slate-300 mb-1">分组</label>
              <input
                value={group}
                onChange={(e) => setGroup(e.target.value)}
                placeholder="如 Home / Production"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white focus:outline-none focus:border-sky-500"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-600 dark:text-slate-300 mb-1">标签（逗号分隔，用于批量执行与 Token 授权）</label>
              <input
                value={tagsText}
                onChange={(e) => setTagsText(e.target.value)}
                placeholder="nas, docker, openwrt"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white focus:outline-none focus:border-sky-500"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-600 dark:text-slate-300 mb-1">备注说明（对 AI 可见）</label>
              <input
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                placeholder="例如：家里 iStoreOS 软路由与 Docker 宿主机"
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white focus:outline-none focus:border-sky-500"
              />
            </div>
          </div>

          <label className="flex items-center justify-between gap-3 rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950/70 p-3.5 cursor-pointer">
            <div className="flex items-center gap-2.5">
              <Bot className="w-5 h-5 text-sky-500 shrink-0" />
              <div>
                <div className="text-xs font-semibold text-slate-800 dark:text-slate-100">允许 AI 智能体通过 MCP 访问此主机</div>
                <div className="text-[11px] text-slate-500">开启后 AI 仅可见别名、分组、标签与备注，绝不暴露真实 IP、端口、用户名或凭据</div>
              </div>
            </div>
            <input
              type="checkbox"
              checked={aiEnabled}
              onChange={(e) => setAiEnabled(e.target.checked)}
              className="h-4 w-4 accent-sky-500"
            />
          </label>

          {/* Encrypted Connection Credentials */}
          <div className="space-y-3 rounded-xl border border-slate-200 dark:border-slate-800 p-4">
            <div className="flex items-center gap-1.5 text-xs font-semibold text-emerald-600 dark:text-emerald-400">
              <Shield className="w-3.5 h-3.5" />
              加密连接信息（AES-256-GCM 密文存储）
            </div>
            <div className="grid grid-cols-12 gap-3">
              <div className="col-span-6 sm:col-span-6">
                <label className="block text-xs text-slate-500 mb-1">主机 IP / 域名 *</label>
                <input
                  required
                  value={address}
                  onChange={(e) => setAddress(e.target.value)}
                  placeholder="192.168.1.2"
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
                />
              </div>
              <div className="col-span-3 sm:col-span-2">
                <label className="block text-xs text-slate-500 mb-1">端口</label>
                <input
                  type="number"
                  value={port}
                  onChange={(e) => setPort(Number(e.target.value))}
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-2 text-slate-900 dark:text-white"
                />
              </div>
              <div className="col-span-3 sm:col-span-4">
                <label className="block text-xs text-slate-500 mb-1">用户名 *</label>
                <input
                  required
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  placeholder="root"
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
                />
              </div>
            </div>

            <div className="flex gap-2 pt-1">
              {(['password', 'key'] as const).map((t) => (
                <button
                  key={t}
                  type="button"
                  onClick={() => setAuthType(t)}
                  className={`px-3 py-1.5 rounded-lg text-xs font-medium border transition cursor-pointer ${
                    authType === t
                      ? 'bg-sky-500/15 border-sky-500 text-sky-600 dark:text-sky-400'
                      : 'border-slate-300 dark:border-slate-700 text-slate-500 hover:text-slate-700 dark:hover:text-slate-300'
                  }`}
                >
                  {t === 'password' ? '密码认证' : '私钥认证'}
                </button>
              ))}
            </div>

            {authType === 'password' ? (
              <div>
                <label className="block text-xs text-slate-500 mb-1">
                  密码 {isEdit && host?.has_password ? '（留空则保持原密码不变）' : ''}
                </label>
                <input
                  type="password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder={isEdit && host?.has_password ? '••••••••（已加密保存）' : '输入 SSH 密码'}
                  className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
                />
              </div>
            ) : (
              <div className="space-y-3">
                <div>
                  <label className="block text-xs text-slate-500 mb-1">
                    PEM / OpenSSH 私钥 {isEdit && host?.has_private_key ? '（留空则保持原私钥不变）' : ''}
                  </label>
                  <textarea
                    rows={4}
                    value={privateKey}
                    onChange={(e) => setPrivateKey(e.target.value)}
                    placeholder="-----BEGIN OPENSSH PRIVATE KEY-----"
                    className="w-full font-mono text-xs rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
                  />
                </div>
                <div>
                  <label className="block text-xs text-slate-500 mb-1">
                    私钥口令（可选） {isEdit && host?.has_passphrase ? '（留空保持不变）' : ''}
                  </label>
                  <input
                    type="password"
                    value={passphrase}
                    onChange={(e) => setPassphrase(e.target.value)}
                    placeholder="无口令请留空"
                    className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
                  />
                </div>
              </div>
            )}
          </div>

          {/* Advanced: Jump Host, Proxy, KeepAlive */}
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <div>
              <label className="block text-xs text-slate-500 mb-1">跳板机 (ProxyJump)</label>
              <select
                value={jumpHostId}
                onChange={(e) => setJumpHostId(e.target.value)}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-2 text-slate-900 dark:text-white"
              >
                <option value="">直连（无跳板机）</option>
                {jumpCandidates.map((h) => (
                  <option key={h.id} value={h.id}>
                    {h.alias} ({h.group})
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="block text-xs text-slate-500 mb-1">代理协议</label>
              <select
                value={proxyType}
                onChange={(e) => setProxyType(e.target.value as '' | 'socks5' | 'http')}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-2 text-slate-900 dark:text-white"
              >
                <option value="">不使用代理</option>
                <option value="socks5">SOCKS5</option>
                <option value="http">HTTP CONNECT</option>
              </select>
            </div>
            <div>
              <label className="block text-xs text-slate-500 mb-1">心跳间隔（秒）</label>
              <input
                type="number"
                min={5}
                max={300}
                value={keepAliveSec}
                onChange={(e) => setKeepAliveSec(Number(e.target.value))}
                className="w-full rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
              />
            </div>
          </div>

          {proxyType && (
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
              <input
                value={proxyAddr}
                onChange={(e) => setProxyAddr(e.target.value)}
                placeholder="代理地址 127.0.0.1:1080"
                className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
              />
              <input
                value={proxyUser}
                onChange={(e) => setProxyUser(e.target.value)}
                placeholder="代理用户名（可选）"
                className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
              />
              <input
                type="password"
                value={proxyPass}
                onChange={(e) => setProxyPass(e.target.value)}
                placeholder={host?.has_proxy_pass ? '代理密码（留空不变）' : '代理密码（可选）'}
                className="rounded-lg border border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-slate-900 dark:text-white"
              />
            </div>
          )}

          {testMsg && (
            <div
              className={`flex items-center gap-2 rounded-lg px-3 py-2 text-xs border ${
                testMsg.ok
                  ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-600 dark:text-emerald-300'
                  : 'bg-rose-500/10 border-rose-500/30 text-rose-600 dark:text-rose-300'
              }`}
            >
              {testMsg.ok ? <CheckCircle2 className="w-4 h-4 shrink-0" /> : <AlertCircle className="w-4 h-4 shrink-0" />}
              <span className="break-all">{testMsg.text}</span>
            </div>
          )}

          {error && (
            <div className="rounded-lg bg-rose-500/10 border border-rose-500/30 px-3 py-2 text-xs text-rose-500 dark:text-rose-300">
              {error}
            </div>
          )}

          <div className="flex items-center justify-between pt-2 border-t border-slate-200 dark:border-slate-800">
            <div>
              {isEdit && (
                <button
                  type="button"
                  onClick={handleTest}
                  disabled={testing}
                  className="inline-flex items-center gap-1.5 px-3 py-2 rounded-lg border border-slate-300 dark:border-slate-700 text-xs font-medium text-slate-700 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
                >
                  {testing && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                  测试连通性
                </button>
              )}
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={onClose}
                className="px-4 py-2 rounded-lg text-xs font-medium text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
              >
                取消
              </button>
              <button
                type="submit"
                disabled={saving}
                className="inline-flex items-center gap-1.5 px-4 py-2 rounded-lg bg-sky-500 hover:bg-sky-400 text-slate-950 font-semibold text-xs cursor-pointer"
              >
                {saving && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
                保存主机
              </button>
            </div>
          </div>
        </form>
      </div>
    </div>
  );
};
