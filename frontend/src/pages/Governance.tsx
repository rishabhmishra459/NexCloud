import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Confirm, Empty, ErrorState, Skeleton, Table, Title, useToast } from '../components/ui'
import { useApp } from '../layouts/Layout'
import { api, errorText, get } from '../services/api'
import { Select, useAction, values } from './Console'

function useList<T>(url: string | undefined) {
  return useQuery({ queryKey: [url], queryFn: () => get<T[]>(url!), enabled: !!url, retry: false })
}
const NeedOrg = () => <Empty>Create an organization on the <Link className="underline" to="/">dashboard</Link> first.</Empty>
const time = (s?: string | null) => (s ? new Date(s).toLocaleString() : '—')

// ---- IAM: Permissions Matrix ----

type PermissionRow = { code: string; category: string; roles: string }

export function Permissions() {
  const { org } = useApp()
  const list = useList<PermissionRow>(org && `/iam/permissions?organizationId=${org.id}`)
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Permissions</Title>
      <Table rows={list.data} rowKey={p => p.code} columns={[
        { header: 'Permission', value: p => p.code, render: p => <code className="rounded bg-slate-100 px-1.5 py-0.5 text-xs dark:bg-slate-800">{p.code}</code> },
        { header: 'Domain', value: p => p.category },
        { header: 'Granted by roles', value: p => p.roles || 'None' },
      ]} />
    </>
  )
}

// ---- IAM: Service Accounts ----

type Role = { id: string; name: string }
type ServiceAccount = { id: string; name: string; email: string; description?: string; projectName?: string; roleName?: string; disabled: boolean }

export function ServiceAccounts() {
  const { org, projects } = useApp()
  const roles = useList<Role>(org && `/iam/roles?organizationId=${org.id}`)
  const list = useList<ServiceAccount>(org && `/iam/service-accounts?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/iam/service-accounts', {
    organizationId: org!.id, projectId: v.projectId || null, roleId: v.roleId || null,
    name: v.name, description: v.description,
  }), 'Service account created')
  const toggle = useAction(({ id, disabled }: { id: string; disabled: boolean }) => api.patch(`/iam/service-accounts/${id}?organizationId=${org!.id}`, { disabled }), 'Service account updated')
  const del = useAction((id: string) => api.delete(`/iam/service-accounts/${id}?organizationId=${org!.id}`), 'Service account deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Service Accounts</Title>
      <form className="card mb-4 grid gap-2 sm:grid-cols-5" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
        <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="ci-deployer" aria-label="Account name" />
        <input className="input" name="description" maxLength={300} placeholder="Description" aria-label="Description" />
        <select className="input" name="projectId" aria-label="Scope"><option value="">Organization</option>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
        <select className="input" name="roleId" aria-label="Role"><option value="">No role</option>{roles.data?.map(r => <option key={r.id} value={r.id}>{r.name}</option>)}</select>
        <button className="btn" disabled={create.isPending}>Create account</button>
      </form>
      {!list.data.length ? <Empty>No service accounts yet.</Empty> : (
        <Table rows={list.data} rowKey={s => s.id} columns={[
          { header: 'Name', value: s => s.name },
          { header: 'Email', value: s => s.email },
          { header: 'Role', value: s => s.roleName ?? 'None' },
          { header: 'Scope', value: s => s.projectName ?? 'Organization' },
          { header: 'Status', value: s => (s.disabled ? 'Disabled' : 'Active') },
          { header: 'Actions', value: () => '', render: s => (
            <div className="flex gap-1">
              <button className="btn-ghost" onClick={() => toggle.mutate({ id: s.id, disabled: !s.disabled })}>{s.disabled ? 'Enable' : 'Disable'}</button>
              <Confirm label="Delete" message={`Delete service account ${s.name}?`} onConfirm={() => del.mutate(s.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

// ---- Security: Overview ----

type SecurityCheck = { title: string; status: string; detail: string }
type DeniedLog = { id: string; action: string; actorEmail?: string; ipAddress?: string; createdAt: string }
type SecurityOverviewData = {
  score: number; mfaEnabled: boolean; emailVerified: boolean; activeSessions: number
  activeApiKeys: number; serviceAccounts: number; deniedEvents7d: number; publicBuckets: number
  checks: SecurityCheck[]; recentDenied: DeniedLog[]
}

export function SecurityOverview() {
  const { org } = useApp()
  const q = useQuery({ queryKey: ['sec-overview', org?.id], enabled: !!org, queryFn: () => get<SecurityOverviewData>(`/security/overview?organizationId=${org!.id}`) })
  if (!org) return <NeedOrg />
  if (q.isError) return <ErrorState error={q.error} />
  if (!q.data) return <Skeleton />
  const d = q.data
  return (
    <>
      <Title>Security Overview</Title>
      <div className="mb-4 grid gap-4 sm:grid-cols-4">
        {[
          ['Security Score', `${d.score} / 100`],
          ['Active Sessions', d.activeSessions],
          ['Active API Keys', d.activeApiKeys],
          ['Denied Events (7d)', d.deniedEvents7d],
        ].map(([label, val]) => (
          <div key={String(label)} className="card"><p className="text-sm text-slate-500">{label}</p><p className="mt-1 text-2xl font-semibold">{val}</p></div>
        ))}
      </div>
      <div className="card mb-4">
        <h2 className="mb-3 font-medium">Posture Checks</h2>
        <ul className="divide-y divide-slate-200 dark:divide-slate-800">
          {d.checks.map(c => (
            <li key={c.title} className="flex flex-wrap items-center justify-between gap-2 py-2.5 text-sm">
              <div><p className="font-medium">{c.title}</p><p className="text-slate-500">{c.detail}</p></div>
              <span className={`rounded-full px-2.5 py-0.5 text-xs font-medium ${c.status === 'PASS' ? 'bg-emerald-100 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-300' : 'bg-amber-100 text-amber-800 dark:bg-amber-950 dark:text-amber-300'}`}>{c.status}</span>
            </li>
          ))}
        </ul>
      </div>
      <div className="card">
        <h2 className="mb-3 font-medium">Recent Denied Requests</h2>
        {!d.recentDenied.length ? <p className="text-sm text-slate-500">No denied events recorded.</p> : (
          <ul className="space-y-2 text-sm">
            {d.recentDenied.map(r => (
              <li key={r.id} className="flex flex-wrap justify-between gap-2 border-b border-slate-100 pb-2 dark:border-slate-800">
                <span><code>{r.action}</code> · {r.actorEmail ?? 'unknown'}</span>
                <span className="text-slate-500">{r.ipAddress} · {time(r.createdAt)}</span>
              </li>
            ))}
          </ul>
        )}
      </div>
    </>
  )
}

// ---- Security: MFA (TOTP + Backup Codes) ----

type MfaStatus = { enabled: boolean; enabledAt?: string | null; pendingSetup: boolean; remainingBackupCodes: number }

export function MfaPage() {
  const client = useQueryClient()
  const toast = useToast()
  const q = useQuery({ queryKey: ['mfa-status'], queryFn: () => get<MfaStatus>('/security/mfa') })
  const [setup, setSetup] = useState<{ secret: string; otpauthUri: string } | null>(null)
  const [backupCodes, setBackupCodes] = useState<string[] | null>(null)

  const startSetup = async () => {
    try {
      const res = await api.post<{ secret: string; otpauthUri: string }>('/security/mfa/setup')
      setSetup(res.data)
      setBackupCodes(null)
    } catch (e) { toast(errorText(e)) }
  }
  const enable = async (code: string) => {
    try {
      const res = await api.post<{ backupCodes: string[] }>('/security/mfa/enable', { code })
      setBackupCodes(res.data.backupCodes)
      setSetup(null)
      toast('MFA enabled')
      client.invalidateQueries({ queryKey: ['mfa-status'] })
    } catch (e) { toast(errorText(e)) }
  }
  const regen = async (currentPassword: string) => {
    try {
      const res = await api.post<{ backupCodes: string[] }>('/security/mfa/backup-codes', { currentPassword })
      setBackupCodes(res.data.backupCodes)
      toast('Backup codes regenerated')
      client.invalidateQueries({ queryKey: ['mfa-status'] })
    } catch (e) { toast(errorText(e)) }
  }
  const disable = async (currentPassword: string) => {
    try {
      await api.post('/security/mfa/disable', { currentPassword })
      setBackupCodes(null)
      toast('MFA disabled')
      client.invalidateQueries({ queryKey: ['mfa-status'] })
    } catch (e) { toast(errorText(e)) }
  }

  if (q.isError) return <ErrorState error={q.error} />
  if (!q.data) return <Skeleton />
  const s = q.data
  return (
    <>
      <Title>Multi-Factor Authentication (MFA)</Title>
      <div className="card mb-4 max-w-xl space-y-3">
        <p className="text-sm">Status: <b className={s.enabled ? 'text-emerald-600' : 'text-amber-600'}>{s.enabled ? 'Enabled' : 'Not enabled'}</b></p>
        {s.enabled && <p className="text-sm text-slate-500">Enrolled {time(s.enabledAt)} · {s.remainingBackupCodes} unused backup code(s).</p>}
        {!s.enabled && !setup && <button className="btn" onClick={startSetup}>Set up authenticator app (TOTP)</button>}
        {setup && (
          <div className="space-y-3 rounded-lg border border-slate-200 p-4 dark:border-slate-700">
            <p className="text-sm">Add this Base32 secret to Google Authenticator, Authy, or 1Password:</p>
            <code className="block break-all rounded bg-slate-100 p-2 text-sm dark:bg-slate-800">{setup.secret}</code>
            <p className="break-all text-xs text-slate-500">{setup.otpauthUri}</p>
            <form className="flex gap-2" onSubmit={e => enable(values(e).code)}>
              <input className="input max-w-40" name="code" pattern="\d{6}" required placeholder="6-digit code" aria-label="6-digit code" />
              <button className="btn">Verify & enable</button>
            </form>
          </div>
        )}
      </div>
      {backupCodes && (
        <div className="card mb-4 max-w-xl border-amber-300 bg-amber-50 dark:border-amber-800 dark:bg-amber-950">
          <h2 className="mb-2 font-medium">Save your backup codes</h2>
          <p className="mb-3 text-sm">Each code can be used once. Only their SHA-256 hashes are stored on the server.</p>
          <div className="grid grid-cols-2 gap-2 font-mono text-sm">{backupCodes.map(c => <div key={c} className="rounded bg-white px-2 py-1 dark:bg-slate-900">{c}</div>)}</div>
        </div>
      )}
      {s.enabled && (
        <div className="grid max-w-xl gap-4 sm:grid-cols-2">
          <form className="card space-y-2" onSubmit={e => { const f = e.currentTarget; regen(values(e).currentPassword); f.reset() }}>
            <h2 className="font-medium">Regenerate backup codes</h2>
            <input className="input" type="password" name="currentPassword" required placeholder="Current password" aria-label="Current password" />
            <button className="btn-ghost">Regenerate</button>
          </form>
          <form className="card space-y-2" onSubmit={e => { const f = e.currentTarget; disable(values(e).currentPassword); f.reset() }}>
            <h2 className="font-medium">Disable MFA</h2>
            <input className="input" type="password" name="currentPassword" required placeholder="Current password" aria-label="Current password" />
            <button className="btn-ghost">Disable MFA</button>
          </form>
        </div>
      )}
    </>
  )
}

// ---- Security: API Keys ----

type ApiKey = { id: string; name: string; keyPrefix: string; scope: string; expiresAt?: string; revokedAt?: string; ownerEmail: string; createdAt: string }

export function ApiKeys() {
  const { org } = useApp()
  const client = useQueryClient()
  const toast = useToast()
  const list = useList<ApiKey>(org && `/security/api-keys?organizationId=${org.id}`)
  const [createdSecret, setCreatedSecret] = useState<string | null>(null)
  const revoke = useAction((id: string) => api.post(`/security/api-keys/${id}/revoke?organizationId=${org!.id}`), 'API key revoked')
  const del = useAction((id: string) => api.delete(`/security/api-keys/${id}?organizationId=${org!.id}`), 'API key deleted')
  const create = async (v: Record<string, string>) => {
    try {
      const res = await api.post<{ secret: string }>('/security/api-keys', { ...v, expiresInDays: Number(v.expiresInDays), organizationId: org!.id })
      setCreatedSecret(res.data.secret)
      toast('API key created')
      client.invalidateQueries()
    } catch (e) { toast(errorText(e)) }
  }
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>API Keys</Title>
      <form className="card mb-4 grid gap-2 sm:grid-cols-4" onSubmit={e => { const f = e.currentTarget; create(values(e)); f.reset() }}>
        <input className="input" name="name" required maxLength={80} placeholder="Key name (e.g. terraform-ci)" aria-label="Key name" />
        <Select name="scope" options={['read-only', 'compute-admin', 'storage-admin', 'full-access']} />
        <input className="input" name="expiresInDays" type="number" min={1} max={365} defaultValue={90} required aria-label="Expires in days" />
        <button className="btn">Create API key</button>
      </form>
      {createdSecret && (
        <div className="card mb-4 border-amber-300 bg-amber-50 dark:border-amber-800 dark:bg-amber-950">
          <div className="mb-2 flex items-center justify-between"><h2 className="font-medium">Copy your new API key now</h2><button className="btn-ghost" onClick={() => setCreatedSecret(null)}>Dismiss</button></div>
          <p className="mb-2 text-sm">This secret is shown only once. Only its SHA-256 hash is stored.</p>
          <code className="block break-all rounded bg-white p-2 text-xs dark:bg-slate-900">{createdSecret}</code>
        </div>
      )}
      {!list.data.length ? <Empty>No API keys yet.</Empty> : (
        <Table rows={list.data} rowKey={k => k.id} columns={[
          { header: 'Name', value: k => k.name },
          { header: 'Prefix', value: k => `${k.keyPrefix}…` },
          { header: 'Scope', value: k => k.scope },
          { header: 'Owner', value: k => k.ownerEmail },
          { header: 'Expires', value: k => time(k.expiresAt) },
          { header: 'Status', value: k => (k.revokedAt ? 'Revoked' : 'Active') },
          { header: 'Actions', value: () => '', render: k => (
            <div className="flex gap-1">
              {!k.revokedAt && <Confirm label="Revoke" message={`Revoke API key ${k.name}?`} onConfirm={() => revoke.mutate(k.id)} />}
              <Confirm label="Delete" message={`Delete API key ${k.name}?`} onConfirm={() => del.mutate(k.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

// ---- Security: Policies ----

type Policy = { enforceMfa: boolean; requireVerifiedEmail: boolean; minPasswordLength: number; sessionTimeoutHours: number; auditRetentionDays: number; allowedIpCidrs: string }

export function SecurityPolicies() {
  const { org } = useApp()
  const q = useQuery({ queryKey: ['sec-policies', org?.id], enabled: !!org, queryFn: () => get<Policy>(`/security/policies?organizationId=${org!.id}`) })
  const save = useAction((v: Record<string, string>) => api.patch('/security/policies', {
    organizationId: org!.id,
    enforceMfa: v.enforceMfa === 'on',
    requireVerifiedEmail: v.requireVerifiedEmail === 'on',
    minPasswordLength: Number(v.minPasswordLength),
    sessionTimeoutHours: Number(v.sessionTimeoutHours),
    auditRetentionDays: Number(v.auditRetentionDays),
    allowedIpCidrs: v.allowedIpCidrs,
  }), 'Security policy saved')
  if (!org) return <NeedOrg />
  if (q.isError) return <ErrorState error={q.error} />
  if (!q.data) return <Skeleton />
  const p = q.data
  return (
    <>
      <Title>Security Policies</Title>
      <form className="card max-w-xl space-y-4" onSubmit={e => save.mutate(values(e))}>
        <label className="flex items-center gap-2 text-sm"><input type="checkbox" name="enforceMfa" defaultChecked={p.enforceMfa} /> Enforce MFA for organization members</label>
        <label className="flex items-center gap-2 text-sm"><input type="checkbox" name="requireVerifiedEmail" defaultChecked={p.requireVerifiedEmail} /> Require verified email addresses</label>
        <div><label className="mb-1 block text-sm text-slate-500">Minimum password length</label><input className="input" type="number" name="minPasswordLength" min={12} max={64} defaultValue={p.minPasswordLength} required /></div>
        <div><label className="mb-1 block text-sm text-slate-500">Session timeout (hours)</label><input className="input" type="number" name="sessionTimeoutHours" min={1} max={720} defaultValue={p.sessionTimeoutHours} required /></div>
        <div><label className="mb-1 block text-sm text-slate-500">Audit log retention (days)</label><input className="input" type="number" name="auditRetentionDays" min={7} max={3650} defaultValue={p.auditRetentionDays} required /></div>
        <div><label className="mb-1 block text-sm text-slate-500">Allowed IP CIDRs</label><input className="input" name="allowedIpCidrs" defaultValue={p.allowedIpCidrs} required maxLength={500} /></div>
        <button className="btn" disabled={save.isPending}>Save policies</button>
      </form>
    </>
  )
}
