export interface UserInfo {
  id: string;
  username: string;
  role: 'admin' | 'user';
  created_at?: number;
  host_count?: number;
  token_count?: number;
}

export interface AuthStatus {
  initialized: boolean;
  unlocked: boolean;
  auto_unlock_enabled: boolean;
  multi_user?: boolean;
  authenticated: boolean;
  user?: UserInfo;
  version: string;
}

export interface AndroidPalette {
  bg: string;
  surface: string;
  surfaceContainer: string;
  surfaceHigh: string;
  onSurface: string;
  onSurfaceVariant: string;
  primary: string;
  onPrimary: string;
  primaryContainer: string;
  onPrimaryContainer: string;
  secondaryContainer: string;
  onSecondaryContainer: string;
  outline: string;
  error: string;
}

export interface HostPublic {
  id: string;
  alias: string;
  group: string;
  tags: string[];
  description: string;
  ai_enabled: boolean;
  address: string;
  port: number;
  username: string;
  auth_type: 'password' | 'key';
  has_password: boolean;
  has_private_key: boolean;
  has_passphrase: boolean;
  jump_host_id: string;
  proxy_type: '' | 'socks5' | 'http';
  proxy_addr: string;
  proxy_user: string;
  has_proxy_pass: boolean;
  keep_alive_sec: number;
  created_at: number;
  updated_at: number;
}

export interface SaveHostInput {
  id?: string;
  alias: string;
  group: string;
  tags: string[];
  description: string;
  ai_enabled: boolean;
  address: string;
  port: number;
  username: string;
  auth_type: 'password' | 'key';
  password?: string;
  update_password?: boolean;
  private_key?: string;
  update_private_key?: boolean;
  passphrase?: string;
  update_passphrase?: boolean;
  jump_host_id: string;
  proxy_type: '' | 'socks5' | 'http';
  proxy_addr: string;
  proxy_user: string;
  proxy_pass?: string;
  update_proxy_pass?: boolean;
  keep_alive_sec: number;
}

export interface TestResult {
  ok: boolean;
  latency_ms: number;
  server_version?: string;
  error?: string;
}

export interface SessionInfo {
  id: string;
  host_id: string;
  host_alias: string;
  owner_type: 'human' | 'ai';
  owner_name: string;
  taken_over_by: string;
  cols: number;
  rows: number;
  viewer_count: number;
  created_at: number;
  last_active_at: number;
  closed: boolean;
}

export interface FileEntry {
  name: string;
  path: string;
  is_dir: boolean;
  is_symlink: boolean;
  size: number;
  mode: string;
  perm_octal: string;
  mod_time: number;
}

export interface DiskMetric {
  filesystem: string;
  mount: string;
  total_kb: number;
  used_kb: number;
  avail_kb: number;
  percent: number;
}

export interface NetMetric {
  interface: string;
  rx_bytes: number;
  tx_bytes: number;
  rx_bps: number;
  tx_bps: number;
}

export interface ProcessMetric {
  pid: string;
  user: string;
  cpu: string;
  mem: string;
  command: string;
}

export interface ServerMetrics {
  host_alias: string;
  os: string;
  kernel: string;
  arch: string;
  uptime_sec: number;
  load_1: number;
  load_5: number;
  load_15: number;
  cpu_percent: number;
  cpu_cores: number;
  mem_total_kb: number;
  mem_used_kb: number;
  mem_percent: number;
  swap_total_kb: number;
  swap_used_kb: number;
  disks: DiskMetric[];
  net_rx_bps: number;
  net_tx_bps: number;
  net_interfaces: NetMetric[];
  top_processes: ProcessMetric[];
  collected_at: number;
  error?: string;
}

export interface Snippet {
  id: string;
  name: string;
  category: string;
  command: string;
  description: string;
  created_at: number;
  updated_at: number;
}

export interface MCPToken {
  id: string;
  name: string;
  token_prefix: string;
  allowed_aliases: string[];
  allowed_tags: string[];
  allowed_tools: string[];
  expires_at: number;
  revoked: boolean;
  created_at: number;
  last_used_at: number;
}

export interface AuditEntry {
  id: number;
  timestamp: number;
  actor_type: 'mcp' | 'human';
  actor_id: string;
  actor_name: string;
  host_alias: string;
  action: string;
  detail: string;
  status: 'ok' | 'error';
  duration_ms: number;
  output_preview: string;
}
