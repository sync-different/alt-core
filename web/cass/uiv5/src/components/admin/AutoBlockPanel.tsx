/**
 * Auto-block panel (Admin > Activity, #3743): on/off switch, block duration and burst threshold,
 * and the list of currently blocked IPs with Unblock. Off by default; see plan §11.
 */

import { useEffect, useState } from 'react';
import {
  Alert,
  Box,
  Button,
  Chip,
  CircularProgress,
  FormControlLabel,
  IconButton,
  Paper,
  Stack,
  Switch,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Tooltip,
  Typography,
} from '@mui/material';
import { LockOpen as UnblockIcon } from '@mui/icons-material';
import { saveSecuritySettings, unblockIp } from '../../services/activityApi';
import type { SecuritySettings } from '../../services/activityApi';

interface Props {
  settings: SecuritySettings | null;
  onChanged: () => void;
}

export function AutoBlockPanel({ settings, onChanged }: Props) {
  const [hours, setHours] = useState('');
  const [threshold, setThreshold] = useState('');
  const [windowS, setWindowS] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!settings) return;
    setHours(String(+(settings.blockMinutes / 60).toFixed(2)));
    setThreshold(String(settings.burstThreshold));
    setWindowS(String(settings.burstWindowSeconds));
  }, [settings]);

  if (!settings) {
    return (
      <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
        <CircularProgress size={18} />
      </Paper>
    );
  }

  const minutes = Math.round(parseFloat(hours) * 60);
  const thr = parseInt(threshold, 10);
  const win = parseInt(windowS, 10);
  const valid = minutes >= 1 && minutes <= 43200 && thr >= 5 && thr <= 10000 && win >= 10 && win <= 3600;
  const dirty = minutes !== settings.blockMinutes || thr !== settings.burstThreshold || win !== settings.burstWindowSeconds;

  const run = async (fn: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    try {
      await fn();
      onChanged();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Request failed');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }} flexWrap="wrap" useFlexGap>
        <FormControlLabel
          control={
            <Switch
              checked={settings.autoblock}
              disabled={busy}
              onChange={(e) => run(() => saveSecuritySettings({ autoblock: e.target.checked }))}
            />
          }
          label={<Typography fontWeight={600}>Auto-block IPs on probe burst</Typography>}
        />
        <TextField
          size="small" label="Block for (hours)" value={hours} sx={{ width: 140 }}
          onChange={(e) => setHours(e.target.value)} disabled={busy}
          error={!(minutes >= 1 && minutes <= 43200)}
        />
        <TextField
          size="small" label="Burst: refused requests" value={threshold} sx={{ width: 170 }}
          onChange={(e) => setThreshold(e.target.value)} disabled={busy}
          error={!(thr >= 5 && thr <= 10000)}
        />
        <TextField
          size="small" label="within (seconds)" value={windowS} sx={{ width: 130 }}
          onChange={(e) => setWindowS(e.target.value)} disabled={busy}
          error={!(win >= 10 && win <= 3600)}
        />
        <Button
          variant="contained" size="small" disabled={busy || !dirty || !valid}
          onClick={() => run(() => saveSecuritySettings({ blockMinutes: minutes, burstThreshold: thr, burstWindowSeconds: win }))}
        >
          Save
        </Button>
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
        When on, an IP that makes {settings.burstThreshold} or more refused requests within {settings.burstWindowSeconds} s is
        refused on every port for {+(settings.blockMinutes / 60).toFixed(2)} h. Loopback, this server and IPs with a
        recent admin session are never blocked.
      </Typography>
      {error && <Alert severity="error" sx={{ mt: 1 }} onClose={() => setError(null)}>{error}</Alert>}

      <Box sx={{ mt: 2 }}>
        <Typography variant="subtitle2" sx={{ mb: 0.5 }}>
          Blocked IPs <Chip size="small" label={settings.blocked.length} sx={{ ml: 0.5 }} />
        </Typography>
        {settings.blocked.length === 0 ? (
          <Typography variant="body2" color="text.secondary">No IP is blocked.</Typography>
        ) : (
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>IP</TableCell>
                <TableCell>Blocked at</TableCell>
                <TableCell>Expires</TableCell>
                <TableCell>Reason</TableCell>
                <TableCell>By</TableCell>
                <TableCell align="right">Refused requests</TableCell>
                <TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {settings.blocked.map((b) => (
                <TableRow key={b.ip}>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{b.ip}</TableCell>
                  <TableCell>{new Date(b.since).toLocaleString()}</TableCell>
                  <TableCell>{new Date(b.expires).toLocaleString()}</TableCell>
                  <TableCell>{b.reason}</TableCell>
                  <TableCell>{b.by}</TableCell>
                  <TableCell align="right">{b.hits}</TableCell>
                  <TableCell align="right">
                    <Tooltip title="Unblock">
                      <span>
                        <IconButton size="small" disabled={busy} onClick={() => run(() => unblockIp(b.ip))}>
                          <UnblockIcon fontSize="small" />
                        </IconButton>
                      </span>
                    </Tooltip>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </Box>
    </Paper>
  );
}
