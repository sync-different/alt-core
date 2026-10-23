/**
 * Activity tab (Admin, epic #3739 / #3744): the security activity log.
 * Columns: Date/time · Severity · Actor · IP · Event. Filters live in the URL query, so a filtered
 * view can be bookmarked. Event text is rendered as plain text (never as HTML, cf. #3717).
 * Plan: internal/PROJECT_TAB_ADMIN_ACTIVITY.md
 */

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import {
  Alert,
  Box,
  Button,
  Checkbox,
  Chip,
  CircularProgress,
  Dialog,
  DialogActions,
  DialogContent,
  DialogContentText,
  DialogTitle,
  FormControl,
  FormControlLabel,
  IconButton,
  InputLabel,
  ListItemText,
  ListSubheader,
  MenuItem,
  Paper,
  Select,
  Stack,
  Switch,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  ToggleButton,
  ToggleButtonGroup,
  Tooltip,
  Typography,
} from '@mui/material';
import {
  AdminPanelSettings as AdminIcon,
  Block as BlockIcon,
  Download as DownloadIcon,
  FilterAltOff as ClearIcon,
  Person as PersonIcon,
  PersonOff as AnonIcon,
  Refresh as RefreshIcon,
} from '@mui/icons-material';
import {
  ACTORS,
  ACTOR_LABEL,
  CATEGORY_LABEL,
  SEVERITIES,
  SEVERITY_LABEL,
  blockIp,
  csvCell,
  fetchActivity,
  fetchSecuritySettings,
  isProtectedIp,
  portLabel,
  statusLabel,
  typeLabel,
} from '../../services/activityApi';
import type { Actor, ActivityEvent, ActivityPage, SecuritySettings, Severity } from '../../services/activityApi';
import { AutoBlockPanel } from './AutoBlockPanel';

const SEV_COLOR: Record<Severity, 'error' | 'warning' | 'info' | 'default'> = {
  critical: 'error', high: 'warning', medium: 'info', low: 'default',
};
const RANGES: { id: string; label: string; ms: number }[] = [
  { id: '1h', label: 'Last hour', ms: 3600e3 },
  { id: '24h', label: 'Last 24 h', ms: 86400e3 },
  { id: '7d', label: 'Last 7 days', ms: 7 * 86400e3 },
  { id: '30d', label: 'Last 30 days', ms: 30 * 86400e3 },
  { id: '90d', label: 'Last 90 days', ms: 90 * 86400e3 },
  { id: 'custom', label: 'Custom…', ms: 0 },
];
const PAGE = 200;

function ActorCell({ actor }: { actor: Actor }) {
  const icon = actor === 'admin' ? <AdminIcon fontSize="small" />
    : actor === 'auth' ? <PersonIcon fontSize="small" /> : <AnonIcon fontSize="small" />;
  return (
    <Stack direction="row" spacing={0.5} alignItems="center" sx={{ color: 'text.secondary', whiteSpace: 'nowrap' }}>
      {icon}
      <span>{ACTOR_LABEL[actor] ?? actor}</span>
    </Stack>
  );
}

// datetime-local value <-> epoch ms (local time)
const toLocalInput = (ms: number) => {
  if (!ms) return '';
  const d = new Date(ms);
  d.setMinutes(d.getMinutes() - d.getTimezoneOffset());
  return d.toISOString().slice(0, 16);
};

export function ActivityTab() {
  const [params, setParams] = useSearchParams();
  const range = params.get('range') ?? '24h';
  const sev = useMemo(() => (params.get('sev') ?? '').split(',').filter(Boolean) as Severity[], [params]);
  const actor = useMemo(() => (params.get('actor') ?? '').split(',').filter(Boolean) as Actor[], [params]);
  const types = useMemo(() => (params.get('type') ?? '').split(',').filter(Boolean), [params]);
  const ports = useMemo(() => (params.get('port') ?? '').split(',').filter(Boolean).map(Number), [params]);
  const statuses = useMemo(() => (params.get('status') ?? '').split(',').filter(Boolean).map(Number), [params]);
  const ip = params.get('ip') ?? '';
  const q = params.get('q') ?? '';
  const from = Number(params.get('from') ?? 0);
  const to = Number(params.get('to') ?? 0);

  const [page, setPage] = useState<ActivityPage | null>(null);
  const [events, setEvents] = useState<ActivityEvent[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [settings, setSettings] = useState<SecuritySettings | null>(null);
  const [auto, setAuto] = useState(false);
  const [ipInput, setIpInput] = useState(ip);
  const [qInput, setQInput] = useState(q);
  const [blockTarget, setBlockTarget] = useState<string | null>(null);
  const [blockError, setBlockError] = useState<string | null>(null);
  const reqId = useRef(0);

  /** Set (or clear) filter keys, keeping the Admin tab selected. */
  const setFilter = useCallback((changes: Record<string, string | null>) => {
    setParams((prev) => {
      const next = new URLSearchParams(prev);
      next.set('tab', 'activity');
      for (const [k, v] of Object.entries(changes)) {
        if (v === null || v === '') next.delete(k); else next.set(k, v);
      }
      return next;
    }, { replace: true });
  }, [setParams]);

  // text inputs: commit to the URL after a short pause
  useEffect(() => { setIpInput(ip); }, [ip]);
  useEffect(() => { setQInput(q); }, [q]);
  useEffect(() => {
    const t = setTimeout(() => { if (ipInput !== ip) setFilter({ ip: ipInput.trim() }); }, 500);
    return () => clearTimeout(t);
  }, [ipInput, ip, setFilter]);
  useEffect(() => {
    const t = setTimeout(() => { if (qInput !== q) setFilter({ q: qInput.trim() }); }, 500);
    return () => clearTimeout(t);
  }, [qInput, q, setFilter]);

  const filters = useCallback(() => {
    const r = RANGES.find((x) => x.id === range);
    const since = range === 'custom' ? from : Date.now() - (r?.ms ?? 86400e3);
    const before = range === 'custom' && to ? to : undefined;
    return { since, before, sev, actor, type: types, ip, q, port: ports, status: statuses, limit: PAGE };
  }, [range, from, to, sev, actor, types, ip, q, ports, statuses]);

  const load = useCallback(async (older = false) => {
    const id = ++reqId.current;
    setLoading(true);
    setError(null);
    try {
      const last = older ? events[events.length - 1] : undefined;
      const res = await fetchActivity({ ...filters(), beforeId: last?.id });
      if (id !== reqId.current) return;   // a newer request superseded this one
      setPage(res);
      setEvents(older ? [...events, ...res.events] : res.events);
    } catch (e) {
      if (id === reqId.current) setError(e instanceof Error ? e.message : 'Failed to load activity');
    } finally {
      if (id === reqId.current) setLoading(false);
    }
  }, [filters, events]);

  const loadSettings = useCallback(async () => {
    try { setSettings(await fetchSecuritySettings()); } catch { /* shown via the activity error */ }
  }, []);

  // reload when the filters change
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { load(false); }, [filters]);
  useEffect(() => { loadSettings(); }, [loadSettings]);
  useEffect(() => {
    if (!auto) return;
    const t = setInterval(() => { load(false); loadSettings(); }, 10000);
    return () => clearInterval(t);
  }, [auto, load, loadSettings]);

  const blockedSet = useMemo(() => new Set(settings?.blocked.map((b) => b.ip) ?? []), [settings]);

  const typeOptions = useMemo(() => {
    const groups: Record<string, string[]> = {};
    for (const [t, d] of Object.entries(page?.types ?? {})) (groups[d.cat] ??= []).push(t);
    return groups;
  }, [page]);

  const toggleList = (key: string, list: string[], value: string) =>
    setFilter({ [key]: (list.includes(value) ? list.filter((v) => v !== value) : [...list, value]).join(',') });

  const exportCsv = () => {
    const lines = ['time,last_time,count,severity,actor,ip,port,event,type,user,status,detail'];
    for (const e of events) {
      lines.push([
        new Date(e.ts).toISOString(), new Date(e.tsLast).toISOString(), e.count, e.sev, e.actor, e.ip, e.port,
        typeLabel(e.type), e.type, e.user ?? '', e.status, e.detail ?? '',
      ].map(csvCell).join(','));
    }
    const csv = '﻿' + lines.join('\r\n') + '\r\n';   // BOM + CRLF so Excel opens it cleanly
    const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8;' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = `activity-${new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19)}.csv`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
  };

  const confirmBlock = async () => {
    if (!blockTarget || !settings) return;
    setBlockError(null);
    try {
      await blockIp(blockTarget, settings.blockMinutes);
      setBlockTarget(null);
      loadSettings();
      load(false);
    } catch (e) {
      setBlockError(e instanceof Error ? e.message : 'Block failed');
    }
  };

  const anyFilter = sev.length || actor.length || types.length || ports.length || statuses.length || ip || q || range !== '24h';

  // keep a selected value in the list even when the current range has no event with it
  const portOptions = [...new Set([...(page?.ports ?? []), ...ports])].sort((a, b) => a - b);
  const statusOptions = [...new Set([...(page?.statuses ?? []), ...statuses])].sort((a, b) => a - b);

  return (
    <Box sx={{ p: 2 }}>
      <AutoBlockPanel settings={settings} onChanged={() => { loadSettings(); load(false); }} />

      {/* 24 h summary: click a severity to filter on it */}
      <Stack direction="row" spacing={1} sx={{ mb: 2 }} flexWrap="wrap" useFlexGap>
        {SEVERITIES.map((s) => (
          <Paper
            key={s} variant="outlined" onClick={() => toggleList('sev', sev, s)}
            sx={{
              px: 2, py: 1, minWidth: 120, cursor: 'pointer',
              borderColor: sev.includes(s) ? `${SEV_COLOR[s] === 'default' ? 'grey' : SEV_COLOR[s]}.main` : undefined,
            }}
          >
            <Typography variant="caption" color="text.secondary">{SEVERITY_LABEL[s]} · 24 h</Typography>
            <Typography variant="h6">{page?.summary24h?.[s] ?? '–'}</Typography>
          </Paper>
        ))}
        {page && page.dropped > 0 && (
          <Alert severity="warning" sx={{ py: 0 }}>
            {page.dropped} events dropped under load since the server started (the log queue was full).
          </Alert>
        )}
        <Box sx={{ flex: 1 }} />
        <Stack direction="row" spacing={1} alignItems="center">
          <FormControlLabel
            control={<Switch size="small" checked={auto} onChange={(e) => setAuto(e.target.checked)} />}
            label={<Typography variant="body2" color="text.secondary">Auto-refresh (10 s)</Typography>}
          />
          <Tooltip title="Refresh">
            <IconButton size="small" onClick={() => { load(false); loadSettings(); }}><RefreshIcon /></IconButton>
          </Tooltip>
          <Button size="small" startIcon={<DownloadIcon />} disabled={!events.length} onClick={exportCsv}>CSV</Button>
        </Stack>
      </Stack>

      {/* Filter bar */}
      <Stack direction="row" spacing={1.5} sx={{ mb: 1.5 }} flexWrap="wrap" useFlexGap alignItems="center">
        <FormControl size="small" sx={{ minWidth: 150 }}>
          <InputLabel>Time</InputLabel>
          <Select
            label="Time" value={range}
            onChange={(e) => setFilter({
              range: e.target.value,
              from: e.target.value === 'custom' ? String(from || Date.now() - 86400e3) : null,
              to: null,
            })}
          >
            {RANGES.map((r) => <MenuItem key={r.id} value={r.id}>{r.label}</MenuItem>)}
          </Select>
        </FormControl>
        {range === 'custom' && (
          <>
            <TextField
              size="small" type="datetime-local" label="From" value={toLocalInput(from)}
              onChange={(e) => setFilter({ from: e.target.value ? String(new Date(e.target.value).getTime()) : null })}
              slotProps={{ inputLabel: { shrink: true } }}
            />
            <TextField
              size="small" type="datetime-local" label="To" value={toLocalInput(to)}
              onChange={(e) => setFilter({ to: e.target.value ? String(new Date(e.target.value).getTime()) : null })}
              slotProps={{ inputLabel: { shrink: true } }}
            />
          </>
        )}
        <ToggleButtonGroup size="small" value={sev} onChange={(_e, v: string[]) => setFilter({ sev: v.join(',') })}>
          {SEVERITIES.map((s) => <ToggleButton key={s} value={s}>{SEVERITY_LABEL[s]}</ToggleButton>)}
        </ToggleButtonGroup>
        <ToggleButtonGroup size="small" value={actor} onChange={(_e, v: string[]) => setFilter({ actor: v.join(',') })}>
          {ACTORS.map((a) => <ToggleButton key={a} value={a}>{ACTOR_LABEL[a]}</ToggleButton>)}
        </ToggleButtonGroup>
        <FormControl size="small" sx={{ minWidth: 200 }}>
          <InputLabel>Event</InputLabel>
          <Select
            multiple label="Event" value={types}
            renderValue={(v) => (v.length === 1 ? typeLabel(v[0]) : `${v.length} event types`)}
            onChange={(e) => {
              const v = e.target.value;
              setFilter({ type: (typeof v === 'string' ? v.split(',') : v).filter(Boolean).join(',') });
            }}
            MenuProps={{ slotProps: { paper: { sx: { maxHeight: 420 } } } }}
          >
            {Object.entries(typeOptions).flatMap(([cat, list]) => [
              <ListSubheader key={`h-${cat}`}>{CATEGORY_LABEL[cat] ?? cat}</ListSubheader>,
              ...list.map((t) => (
                <MenuItem key={t} value={t} dense>
                  <Checkbox size="small" checked={types.includes(t)} />
                  <ListItemText primary={typeLabel(t)} />
                </MenuItem>
              )),
            ])}
          </Select>
        </FormControl>
        <FormControl size="small" sx={{ minWidth: 130 }}>
          <InputLabel>Port</InputLabel>
          <Select
            multiple label="Port" value={ports}
            renderValue={(v) => (v.length === 1 ? portLabel(v[0]) : `${v.length} ports`)}
            onChange={(e) => {
              const v = e.target.value;
              setFilter({ port: (typeof v === 'string' ? v.split(',').map(Number) : v).join(',') });
            }}
          >
            {portOptions.map((p) => (
              <MenuItem key={p} value={p} dense>
                <Checkbox size="small" checked={ports.includes(p)} />
                <ListItemText primary={portLabel(p)} />
              </MenuItem>
            ))}
          </Select>
        </FormControl>
        <FormControl size="small" sx={{ minWidth: 150 }}>
          <InputLabel>HTTP status</InputLabel>
          <Select
            multiple label="HTTP status" value={statuses}
            renderValue={(v) => (v.length === 1 ? statusLabel(v[0]) : `${v.length} statuses`)}
            onChange={(e) => {
              const v = e.target.value;
              setFilter({ status: (typeof v === 'string' ? v.split(',').map(Number) : v).join(',') });
            }}
          >
            {statusOptions.map((st) => (
              <MenuItem key={st} value={st} dense>
                <Checkbox size="small" checked={statuses.includes(st)} />
                <ListItemText primary={statusLabel(st)} />
              </MenuItem>
            ))}
          </Select>
        </FormControl>
        <TextField
          size="small" label="IP or prefix" value={ipInput} sx={{ width: 200 }}
          onChange={(e) => setIpInput(e.target.value)}
        />
        <TextField
          size="small" label="Search user, path, detail" value={qInput} sx={{ width: 220 }}
          onChange={(e) => setQInput(e.target.value)}
        />
        <Tooltip title="Clear filters">
          <span>
            <IconButton
              size="small" disabled={!anyFilter}
              onClick={() => setFilter({ range: null, from: null, to: null, sev: null, actor: null, type: null, port: null, status: null, ip: null, q: null })}
            >
              <ClearIcon />
            </IconButton>
          </span>
        </Tooltip>
      </Stack>

      {error && <Alert severity="error" sx={{ mb: 1 }}>{error}</Alert>}

      <TableContainer component={Paper} variant="outlined">
        <Table size="small" stickyHeader>
          <TableHead>
            <TableRow>
              <TableCell sx={{ width: 175 }}>Date/time</TableCell>
              <TableCell sx={{ width: 95 }}>Severity</TableCell>
              <TableCell sx={{ width: 150 }}>Actor</TableCell>
              <TableCell sx={{ width: 150 }}>IP</TableCell>
              <TableCell sx={{ width: 70 }}>Port</TableCell>
              <TableCell sx={{ width: 80 }}>Status</TableCell>
              <TableCell>Event</TableCell>
              <TableCell sx={{ width: 40 }} />
            </TableRow>
          </TableHead>
          <TableBody>
            {events.map((e) => (
              <TableRow key={e.id} hover>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>
                  {new Date(e.ts).toLocaleString()}
                  {e.count > 1 && (
                    <Tooltip title={`${e.count} identical events, last at ${new Date(e.tsLast).toLocaleString()}`}>
                      <Chip size="small" label={`×${e.count}`} sx={{ ml: 0.5, height: 18 }} />
                    </Tooltip>
                  )}
                </TableCell>
                <TableCell>
                  <Chip size="small" color={SEV_COLOR[e.sev]} label={SEVERITY_LABEL[e.sev] ?? e.sev}
                    variant={e.sev === 'low' ? 'outlined' : 'filled'} />
                </TableCell>
                <TableCell><ActorCell actor={e.actor} /></TableCell>
                <TableCell>
                  <Tooltip title="Filter on this IP">
                    <Typography
                      component="span" variant="body2"
                      sx={{ fontFamily: 'monospace', cursor: 'pointer', '&:hover': { textDecoration: 'underline' } }}
                      onClick={() => setFilter({ ip: e.ip })}
                    >
                      {e.ip}
                    </Typography>
                  </Tooltip>
                  {blockedSet.has(e.ip) && <Chip size="small" color="error" variant="outlined" label="blocked" sx={{ ml: 0.5, height: 18 }} />}
                </TableCell>
                <TableCell>
                  {e.port ? (
                    <Tooltip title={`${portLabel(e.port)} — filter on this port`}>
                      <Typography component="span" variant="body2"
                        sx={{ fontFamily: 'monospace', cursor: 'pointer', '&:hover': { textDecoration: 'underline' } }}
                        onClick={() => setFilter({ port: String(e.port) })}>
                        {e.port}
                      </Typography>
                    </Tooltip>
                  ) : <Typography component="span" variant="body2" color="text.secondary">–</Typography>}
                </TableCell>
                <TableCell>
                  {e.status ? (
                    <Tooltip title={`${statusLabel(e.status)} — filter on this status`}>
                      <Typography component="span" variant="body2"
                        sx={{
                          fontFamily: 'monospace', cursor: 'pointer', '&:hover': { textDecoration: 'underline' },
                          color: e.status >= 400 ? 'error.main' : 'success.main',
                        }}
                        onClick={() => setFilter({ status: String(e.status) })}>
                        {e.status}
                      </Typography>
                    </Tooltip>
                  ) : <Typography component="span" variant="body2" color="text.secondary">–</Typography>}
                </TableCell>
                <TableCell>
                  <Tooltip
                    title={`${CATEGORY_LABEL[e.cat] ?? e.cat}${e.user ? ` · user ${e.user}` : ''}`}
                  >
                    <Box>
                      <Typography
                        component="span" variant="body2" fontWeight={500}
                        sx={{ cursor: 'pointer', '&:hover': { textDecoration: 'underline' } }}
                        onClick={() => setFilter({ type: e.type })}
                      >
                        {typeLabel(e.type)}
                      </Typography>
                      {e.user && <Typography component="span" variant="body2" color="text.secondary"> · {e.user}</Typography>}
                      {e.detail && (
                        <Typography variant="caption" component="div" color="text.secondary"
                          sx={{ fontFamily: 'monospace', wordBreak: 'break-all' }}>
                          {e.detail}
                        </Typography>
                      )}
                    </Box>
                  </Tooltip>
                </TableCell>
                <TableCell>
                  <Tooltip title={isProtectedIp(e.ip) ? 'This IP cannot be blocked' : blockedSet.has(e.ip) ? 'Already blocked' : 'Block this IP now'}>
                    <span>
                      <IconButton size="small" disabled={isProtectedIp(e.ip) || blockedSet.has(e.ip)} onClick={() => setBlockTarget(e.ip)}>
                        <BlockIcon fontSize="small" />
                      </IconButton>
                    </span>
                  </Tooltip>
                </TableCell>
              </TableRow>
            ))}
            {!loading && events.length === 0 && (
              <TableRow>
                <TableCell colSpan={8}>
                  <Typography variant="body2" color="text.secondary" sx={{ py: 2, textAlign: 'center' }}>
                    No events match these filters.
                  </Typography>
                </TableCell>
              </TableRow>
            )}
          </TableBody>
        </Table>
      </TableContainer>

      <Stack direction="row" spacing={2} alignItems="center" sx={{ mt: 1 }}>
        <Typography variant="body2" color="text.secondary">
          Showing {events.length} of {page?.total ?? 0}
        </Typography>
        {loading && <CircularProgress size={16} />}
        {page && events.length < page.total && (
          <Button size="small" disabled={loading} onClick={() => load(true)}>Load older</Button>
        )}
      </Stack>

      <Dialog open={!!blockTarget} onClose={() => setBlockTarget(null)}>
        <DialogTitle>Block {blockTarget}?</DialogTitle>
        <DialogContent>
          <DialogContentText>
            Every request from this IP will be refused on all ports for{' '}
            {settings ? +(settings.blockMinutes / 60).toFixed(2) : 24} h. You can unblock it at any time.
          </DialogContentText>
          {blockError && <Alert severity="error" sx={{ mt: 1 }}>{blockError}</Alert>}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setBlockTarget(null)}>Cancel</Button>
          <Button color="error" variant="contained" onClick={confirmBlock}>Block</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
}
