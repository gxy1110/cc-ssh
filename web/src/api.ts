import type {
  AuditEntry,
  AuthStatus,
  FileEntry,
  HostPublic,
  MCPToken,
  SaveHostInput,
  ServerMetrics,
  SessionInfo,
  Snippet,
  TestResult,
  UserInfo,
} from './types';

async function request<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await fetch(url, {
    credentials: 'same-origin',
    ...init,
    headers: {
      ...(init?.body && !(init.body instanceof FormData) ? { 'Content-Type': 'application/json' } : {}),
      ...(init?.headers ?? {}),
    },
  });
  if (res.status === 401 && !url.startsWith('/api/auth/')) window.dispatchEvent(new Event('ssh-locked'));
  if (!res.ok) {
    let msg = `HTTP ${res.status}`;
    try {
      const data = await res.json();
      if (data?.error) msg = data.error;
    } catch {
      // ignore
    }
    throw new Error(msg);
  }
  return res.json() as Promise<T>;
}

export function wsUrl(path: string): string {
  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${proto}//${window.location.host}${path}`;
}

export const api = {
  // Auth & Users
  authStatus: () => request<AuthStatus>('/api/auth/status'),
  setup: (password: string, username = 'admin') =>
    request<{ ok: boolean; user?: UserInfo }>('/api/auth/setup', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    }),
  login: (password: string, username = 'admin') =>
    request<{ ok: boolean; user?: UserInfo }>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    }),
  logout: () => request<{ ok: boolean }>('/api/auth/logout', { method: 'POST' }),
  lock: () => request<{ ok: boolean }>('/api/auth/lock', { method: 'POST' }),
  changePassword: (old_password: string, new_password: string) =>
    request<{ ok: boolean }>('/api/auth/change-password', { method: 'POST', body: JSON.stringify({ old_password, new_password }) }),
  setAutoUnlock: (enable: boolean) =>
    request<{ ok: boolean; auto_unlock_enabled: boolean }>('/api/auth/auto-unlock', { method: 'POST', body: JSON.stringify({ enable }) }),
  listUsers: () => request<{ users: UserInfo[] }>('/api/users'),
  createUser: (username: string, password: string, role: 'admin' | 'user' = 'user') =>
    request<{ user: UserInfo }>('/api/users', {
      method: 'POST',
      body: JSON.stringify({ username, password, role }),
    }),
  deleteUser: (id: string) => request<{ ok: boolean }>(`/api/users/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  resetUserPassword: (id: string, password: string) =>
    request<{ ok: boolean }>(`/api/users/${encodeURIComponent(id)}/reset-password`, {
      method: 'POST',
      body: JSON.stringify({ password }),
    }),

  // Hosts
  listHosts: () => request<{ hosts: HostPublic[] }>('/api/hosts'),
  saveHost: (input: SaveHostInput) =>
    input.id
      ? request<{ host: HostPublic }>(`/api/hosts/${encodeURIComponent(input.id)}`, { method: 'PUT', body: JSON.stringify(input) })
      : request<{ host: HostPublic }>('/api/hosts', { method: 'POST', body: JSON.stringify(input) }),
  deleteHost: (id: string) => request<{ ok: boolean }>(`/api/hosts/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  testHost: (id: string) => request<TestResult>(`/api/hosts/${encodeURIComponent(id)}/test`, { method: 'POST' }),

  // Sessions
  listSessions: () => request<{ sessions: SessionInfo[] }>('/api/sessions'),
  createSession: (host_id: string, cols = 120, rows = 36) =>
    request<{ session: SessionInfo }>('/api/sessions', { method: 'POST', body: JSON.stringify({ host_id, cols, rows }) }),
  takeoverSession: (id: string) => request<{ session: SessionInfo }>(`/api/sessions/${encodeURIComponent(id)}/takeover`, { method: 'POST' }),
  releaseSession: (id: string) => request<{ session: SessionInfo }>(`/api/sessions/${encodeURIComponent(id)}/release`, { method: 'POST' }),
  closeSession: (id: string) => request<{ ok: boolean }>(`/api/sessions/${encodeURIComponent(id)}`, { method: 'DELETE' }),

  // SFTP
  sftpList: (hostId: string, path = '') =>
    request<{ path: string; entries: FileEntry[] }>(`/api/sftp/${encodeURIComponent(hostId)}/list?path=${encodeURIComponent(path)}`),
  sftpRead: (hostId: string, path: string) =>
    request<{ path: string; content: string; total_size: number; truncated: boolean }>(
      `/api/sftp/${encodeURIComponent(hostId)}/read?path=${encodeURIComponent(path)}`,
    ),
  sftpWrite: (hostId: string, path: string, content: string, backup = false) =>
    request<{ ok: boolean }>(`/api/sftp/${encodeURIComponent(hostId)}/write`, {
      method: 'PUT',
      body: JSON.stringify({ path, content, backup }),
    }),
  sftpMkdir: (hostId: string, path: string) =>
    request<{ ok: boolean }>(`/api/sftp/${encodeURIComponent(hostId)}/mkdir`, { method: 'POST', body: JSON.stringify({ path }) }),
  sftpRename: (hostId: string, old_path: string, new_path: string) =>
    request<{ ok: boolean }>(`/api/sftp/${encodeURIComponent(hostId)}/rename`, {
      method: 'POST',
      body: JSON.stringify({ old_path, new_path }),
    }),
  sftpChmod: (hostId: string, path: string, mode: string) =>
    request<{ ok: boolean }>(`/api/sftp/${encodeURIComponent(hostId)}/chmod`, {
      method: 'POST',
      body: JSON.stringify({ path, mode }),
    }),
  sftpRemove: (hostId: string, path: string) =>
    request<{ ok: boolean }>(`/api/sftp/${encodeURIComponent(hostId)}/remove?path=${encodeURIComponent(path)}`, { method: 'DELETE' }),
  sftpBatchRemove: (hostId: string, paths: string[]) =>
    request<{ ok: boolean; deleted: number }>(`/api/sftp/${encodeURIComponent(hostId)}/batch-remove`, {
      method: 'POST',
      body: JSON.stringify({ paths }),
    }),
  sftpBatchChmod: (hostId: string, paths: string[], mode: string) =>
    request<{ ok: boolean; updated: number }>(`/api/sftp/${encodeURIComponent(hostId)}/batch-chmod`, {
      method: 'POST',
      body: JSON.stringify({ paths, mode }),
    }),
  sftpDownloadZip: async (hostId: string, paths: string[]): Promise<Blob> => {
    const res = await fetch(`/api/sftp/${encodeURIComponent(hostId)}/download-zip`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ paths }),
    });
    if (res.status === 401) window.dispatchEvent(new Event('ssh-locked'));
    if (!res.ok) {
      const err = await res.json().catch(() => ({ error: `HTTP ${res.status}` }));
      throw new Error(err.error || 'download zip failed');
    }
    return res.blob();
  },
  sftpUpload: (hostId: string, dirPath: string, files: FileList | File[]) => {
    const fd = new FormData();
    Array.from(files).forEach((f) => fd.append('files', f, f.name));
    return request<{ ok: boolean; uploaded: number }>(
      `/api/sftp/${encodeURIComponent(hostId)}/upload?path=${encodeURIComponent(dirPath)}`,
      { method: 'POST', body: fd },
    );
  },
  sftpDownloadUrl: (hostId: string, filePath: string) =>
    `/api/sftp/${encodeURIComponent(hostId)}/download?path=${encodeURIComponent(filePath)}`,
  sftpPreviewUrl: (hostId: string, filePath: string) =>
    `/api/sftp/${encodeURIComponent(hostId)}/preview?path=${encodeURIComponent(filePath)}`,

  // Monitor
  monitorSnapshot: (hostId: string) => request<ServerMetrics>(`/api/monitor/${encodeURIComponent(hostId)}`),

  // Snippets
  listSnippets: () => request<{ snippets: Snippet[] }>('/api/snippets'),
  saveSnippet: (s: Partial<Snippet>) =>
    s.id
      ? request<{ snippet: Snippet }>(`/api/snippets/${encodeURIComponent(s.id)}`, { method: 'PUT', body: JSON.stringify(s) })
      : request<{ snippet: Snippet }>('/api/snippets', { method: 'POST', body: JSON.stringify(s) }),
  deleteSnippet: (id: string) => request<{ ok: boolean }>(`/api/snippets/${encodeURIComponent(id)}`, { method: 'DELETE' }),

  // MCP Tokens & Audit & Backup
  listTokens: () => request<{ tokens: MCPToken[] }>('/api/mcp/tokens'),
  createToken: (payload: {
    name: string;
    allowed_aliases: string[];
    allowed_tags: string[];
    allowed_tools: string[];
    expires_in_days: number;
  }) => request<{ token: MCPToken; raw_token: string }>('/api/mcp/tokens', { method: 'POST', body: JSON.stringify(payload) }),
  revokeToken: (id: string) => request<{ ok: boolean }>(`/api/mcp/tokens/${encodeURIComponent(id)}/revoke`, { method: 'POST' }),
  deleteToken: (id: string) => request<{ ok: boolean }>(`/api/mcp/tokens/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  listMCPTools: () => request<{ tools: string[] }>('/api/mcp/tools'),
  listAudit: (params: { limit?: number; offset?: number; host_alias?: string; actor_type?: string } = {}) => {
    const qs = new URLSearchParams();
    if (params.limit) qs.set('limit', String(params.limit));
    if (params.offset) qs.set('offset', String(params.offset));
    if (params.host_alias) qs.set('host_alias', params.host_alias);
    if (params.actor_type) qs.set('actor_type', params.actor_type);
    return request<{ items: AuditEntry[]; total: number }>(`/api/audit?${qs.toString()}`);
  },
  exportBackup: async (password: string): Promise<Blob> => {
    const res = await fetch('/api/backup/export', {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ password }),
    });
    if (res.status === 401) window.dispatchEvent(new Event('ssh-locked'));
    if (!res.ok) {
      const err = await res.json().catch(() => ({ error: `HTTP ${res.status}` }));
      throw new Error(err.error || 'export failed');
    }
    return res.blob();
  },
  importBackup: (bundle: unknown, password: string, mode: 'merge' | 'replace') =>
    request<{ hosts_imported: number; snippets_imported: number }>('/api/backup/import', {
      method: 'POST',
      body: JSON.stringify({ bundle, password, mode }),
    }),
};
