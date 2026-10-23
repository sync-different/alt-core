/**
 * Admin Page
 * Admin-only page with sub-tab navigation for admin operations.
 * First sub-tab: Current Logins. The Activity tab (#3744) keeps its filters in the URL, so
 * `?tab=activity` opens it directly (bookmarkable filtered views).
 */

import { useState } from 'react';
import { useSelector } from 'react-redux';
import { useSearchParams } from 'react-router-dom';
import { Box, Tabs, Tab, Alert } from '@mui/material';
import { selectIsAdmin } from '../store/slices/authSlice';
import { CurrentLoginsTab } from '../components/admin/CurrentLoginsTab';
import { UsersTab } from '../components/admin/UsersTab';
import { DataIntegrityTab } from '../components/admin/DataIntegrityTab';
import { FileTypesTab } from '../components/admin/FileTypesTab';
import { ActivityTab } from '../components/admin/ActivityTab';

const ACTIVITY_TAB = 4;

export function AdminPage() {
  const isAdmin = useSelector(selectIsAdmin);
  const [params, setParams] = useSearchParams();
  const [activeTab, setActiveTab] = useState(params.get('tab') === 'activity' ? ACTIVITY_TAB : 0);

  const selectTab = (tab: number) => {
    setActiveTab(tab);
    // only the Activity tab uses the URL; leaving it drops its filters from the address bar
    setParams(tab === ACTIVITY_TAB ? { tab: 'activity' } : {}, { replace: true });
  };

  if (!isAdmin) {
    return (
      <Box sx={{ p: 4 }}>
        <Alert severity="error">
          Access denied. This page is only available to administrators.
        </Alert>
      </Box>
    );
  }

  return (
    <Box sx={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
      {/* Sub-tab navigation */}
      <Box sx={{ borderBottom: 1, borderColor: 'divider', bgcolor: 'background.paper' }}>
        <Tabs
          value={activeTab}
          onChange={(_e, newValue) => selectTab(newValue)}
          sx={{ px: 2 }}
        >
          <Tab label="Current Logins" />
          <Tab label="Users" />
          <Tab label="Data Integrity" />
          <Tab label="File types" />
          <Tab label="Activity" />
        </Tabs>
      </Box>

      {/* Tab content */}
      <Box sx={{ flex: 1, overflow: 'auto' }}>
        {activeTab === 0 && <CurrentLoginsTab />}
        {activeTab === 1 && <UsersTab />}
        {activeTab === 2 && <DataIntegrityTab />}
        {activeTab === 3 && <FileTypesTab />}
        {activeTab === ACTIVITY_TAB && <ActivityTab />}
      </Box>
    </Box>
  );
}
