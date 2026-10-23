/**
 * activityApi — admin "Activity" tab: the security activity log and auto-block (epic #3739).
 * Backend: getsecurityactivity-json.fn, getsecuritysettings-json.fn, setsecuritysettings-json.fn,
 * blockip.fn, unblockip.fn (utils.SecurityLog / utils.SecurityStore). All admin-only.
 * See internal/PROJECT_TAB_ADMIN_ACTIVITY.md.
 *
 * baseURL '' (same origin) for the same reason as fileTypesApi: the setters send X-Alt-Request (the
 * server's CSRF guard), which would trigger a CORS preflight the server doesn't answer.
 */
import api from './api';

export type Severity = 'critical' | 'high' | 'medium' | 'low';
export type Actor = 'unauth' | 'auth' | 'admin';

export interface ActivityEvent {
  id: number;
  ts: number;        // first occurrence (ms)
  tsLast: number;    // last occurrence when collapsed (count > 1)
  sev: Severity;
  actor: Actor;
  cat: string;
  type: string;
  ip: string;
  port: number;
  user: string | null;
  detail: string | null;
  status: number;
  count: number;
}

export interface ActivityPage {
  events: ActivityEvent[];
  total: number;
  summary24h: Record<Severity, number>;
  dropped: number;
  types: Record<string, { cat: string; sev: Severity }>;
  ports: number[];      // ports seen in the selected time range (0 = not port-specific)
  statuses: number[];   // HTTP statuses seen in the selected time range (0 = no HTTP response)
}

export interface ActivityFilters {
  since?: number;
  before?: number;
  sev?: Severity[];
  actor?: Actor[];
  type?: string[];
  ip?: string;
  q?: string;
  port?: number[];
  status?: number[];
  beforeId?: number;
  limit?: number;
}

export interface BlockedIp {
  ip: string;
  since: number;
  expires: number;
  reason: string;
  by: string;
  hits: number;
}

export interface SecuritySettings {
  autoblock: boolean;
  blockMinutes: number;
  burstThreshold: number;
  burstWindowSeconds: number;
  dropped: number;
  blocked: BlockedIp[];
}

export const SEVERITIES: Severity[] = ['critical', 'high', 'medium', 'low'];
export const ACTORS: Actor[] = ['unauth', 'auth', 'admin'];

export const SEVERITY_LABEL: Record<Severity, string> = {
  critical: 'Critical', high: 'High', medium: 'Medium', low: 'Low',
};
export const ACTOR_LABEL: Record<Actor, string> = {
  unauth: 'Unauthenticated', auth: 'Authenticated', admin: 'Admin',
};
export const CATEGORY_LABEL: Record<string, string> = {
  unauth: 'Unauthenticated requests',
  login: 'Logins',
  refusal: 'Security refusals',
  session: 'Sessions',
  admin_change: 'Admin changes',
  lan: 'LAN discovery',
  block: 'Auto-block',
};

/** Human-readable event names. Unknown types fall back to the raw type. */
export const TYPE_LABEL: Record<string, string> = {
  get_refused: 'Unauthenticated GET refused',
  post_refused: 'Unauthenticated POST refused',
  upload_refused: 'Upload refused (no session)',
  user_login: 'User login',
  admin_login: 'Admin login',
  login_failed: 'Login failed',
  login_failed_admin: 'Admin login failed',
  admin_bruteforce: 'Admin password brute force',
  login_rate_limited: 'Login while locked out',
  path_traversal: 'Path traversal attempt',
  publink_scope: 'Public link used outside its scope',
  csrf_refused_admin: 'Cross-site request refused (admin)',
  csrf_refused: 'Cross-site request refused',
  acl_denied: 'Folder permission denied',
  upload_refused_publink: 'Upload refused (public-link token)',
  dangerous_endpoint: 'Retired or dangerous endpoint requested',
  admin_refused: 'Admin action refused',
  probe_burst: 'Probe burst',
  upload_too_large: 'Upload refused: too large',
  upload_disk_full: 'Upload refused: disk almost full',
  post_too_large: 'POST refused: too large',
  login_lockout: 'Login lockout',
  logout: 'Logout',
  session_expired: 'Session expired',
  session_revoked: 'Session revoked by admin',
  user_added: 'User added',
  user_removed: 'User removed',
  user_password_changed: 'User password changed',
  user_email_changed: 'User email changed',
  admin_password_changed: 'Admin password changed',
  acl_changed: 'Folder permissions changed',
  share_changed: 'Share changed',
  scan_folders_changed: 'Scan folders changed',
  file_types_changed: 'File types changed',
  config_changed: 'Server config changed',
  setup_changed: 'Setup wizard saved',
  server_shutdown: 'Server shutdown',
  ip_blocked_by_admin: 'IP blocked by admin',
  ip_unblocked_by_admin: 'IP unblocked by admin',
  autoblock_settings_changed: 'Auto-block settings changed',
  lan_probe: 'LAN discovery probe answered',
  ip_blocked: 'IP auto-blocked',
  block_skipped: 'Probe burst from a protected IP (not blocked)',
  blocked_request: 'Request from a blocked IP',
  ip_unblocked: 'Block expired',
};

/** What each port is, for the Port column and filter. */
export const PORT_LABEL: Record<number, string> = {
  8081: 'web', 8086: 'audio', 8087: 'upload', 1233: 'UDP discovery',
};

const STATUS_TEXT: Record<number, string> = {
  200: 'OK', 400: 'Bad Request', 401: 'Unauthorized', 403: 'Forbidden', 404: 'Not Found',
  405: 'Method Not Allowed', 413: 'Payload Too Large', 429: 'Too Many Requests', 507: 'Insufficient Storage',
};

/** "401 Unauthorized"; 0 means the event had no HTTP response (e.g. a probe burst or a UDP probe). */
export function statusLabel(s: number): string {
  if (!s) return 'none';
  return STATUS_TEXT[s] ? `${s} ${STATUS_TEXT[s]}` : String(s);
}

export function portLabel(p: number): string {
  if (!p) return 'none';
  return PORT_LABEL[p] ? `${p} ${PORT_LABEL[p]}` : String(p);
}

export function typeLabel(t: string): string {
  return TYPE_LABEL[t] ?? t;
}

type Raw = Record<string, unknown>;

function parse(data: unknown): Raw {
  const d = (typeof data === 'string' ? JSON.parse(data || '{}') : data) as Raw;
  if (!d || typeof d !== 'object' || d.error) {
    throw new Error(String(d?.error ?? 'Request failed (admin session required)'));
  }
  return d;
}

export async function fetchActivity(f: ActivityFilters): Promise<ActivityPage> {
  const params: Record<string, string | number> = { _t: Date.now() };
  if (f.since) params.since = f.since;
  if (f.before) params.before = f.before;
  if (f.sev?.length) params.sev = f.sev.join(',');
  if (f.actor?.length) params.actor = f.actor.join(',');
  if (f.type?.length) params.type = f.type.join(',');
  if (f.ip) params.ip = f.ip;
  if (f.q) params.q = f.q;
  if (f.port?.length) params.port = f.port.join(',');
  if (f.status?.length) params.status = f.status.join(',');
  if (f.beforeId) params.beforeid = f.beforeId;
  params.limit = f.limit ?? 200;
  const res = await api.get('/cass/getsecurityactivity-json.fn', { baseURL: '', params });
  return parse(res.data) as unknown as ActivityPage;
}

export async function fetchSecuritySettings(): Promise<SecuritySettings> {
  const res = await api.get('/cass/getsecuritysettings-json.fn', { baseURL: '', params: { _t: Date.now() } });
  return parse(res.data) as unknown as SecuritySettings;
}

async function setter(endpoint: string, params: Record<string, string | number | boolean>): Promise<void> {
  const res = await api.get(`/cass/${endpoint}`, {
    baseURL: '',
    params: { ...params, _t: Date.now() },
    headers: { 'X-Alt-Request': '1' },
  });
  const d = (typeof res.data === 'string' ? JSON.parse(res.data || '{}') : res.data) as Raw;
  if (!d || d.success !== true) throw new Error(String(d?.error ?? 'Request failed'));
}

export function saveSecuritySettings(s: {
  autoblock?: boolean;
  blockMinutes?: number;
  burstThreshold?: number;
  burstWindowSeconds?: number;
}): Promise<void> {
  const p: Record<string, string | number | boolean> = {};
  if (s.autoblock !== undefined) p.autoblock = s.autoblock;
  if (s.blockMinutes !== undefined) p.blockminutes = s.blockMinutes;
  if (s.burstThreshold !== undefined) p.burstthreshold = s.burstThreshold;
  if (s.burstWindowSeconds !== undefined) p.burstwindowseconds = s.burstWindowSeconds;
  return setter('setsecuritysettings-json.fn', p);
}

export function blockIp(ip: string, minutes: number): Promise<void> {
  return setter('blockip.fn', { ip, minutes, reason: 'blocked by admin from the Activity tab' });
}

export function unblockIp(ip: string): Promise<void> {
  return setter('unblockip.fn', { ip });
}

/** A cell that a spreadsheet would run as a formula (=, +, -, @, tab, CR) is prefixed with '. */
export function csvCell(v: unknown): string {
  let s = v === null || v === undefined ? '' : String(v);
  if (/^[=+\-@\t\r]/.test(s)) s = `'${s}`;
  return `"${s.replace(/"/g, '""')}"`;
}

/** IPs the server refuses to block (mirrors SecurityLog.neverBlock's loopback rule). */
export function isProtectedIp(ip: string): boolean {
  return !ip || ip === '-' || ip.startsWith('127.') || ip === '::1' || ip === '0:0:0:0:0:0:0:1';
}
