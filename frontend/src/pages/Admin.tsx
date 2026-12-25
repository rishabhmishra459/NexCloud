import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Confirm, Empty, ErrorState, Skeleton, Table, Title } from '../components/ui'
import { useApp } from '../layouts/Layout'
import { api, get } from '../services/api'
import { useAction, values } from './Console'

type Role = { id: string; name: string; builtIn: boolean; permissions: string }
type Member = { userId: string; email: string; displayName: string; assignmentId?: string; role?: string; project?: string }
type Session = { id: string; userAgent?: string; ipAddress?: string; lastSeenAt: string; current: boolean }
type Log = { id: string; action: string; result: string; actorEmail?: string; createdAt: string; ipAddress?: string }

function useList<T>(url: string | undefined) {
  return useQuery({ queryKey: [url], queryFn: () => get<T[]>(url!), enabled: !!url, retry: false })
}
const time = (s: string) => new Date(s).toLocaleString()

export function Users() {
  const { org, projects } = useApp()
  const members = useList<Member>(org && `/iam/members?organizationId=${org.id}`)
  const roles = useList<Role>(org && `/iam/roles?organizationId=${org.id}`)
  const invite = useAction((v: Record<string, string>) => api.post('/iam/invitations', { ...v, projectId: v.projectId || null, organizationId: org!.id }), 'Invitation sent')
  const unassign = useAction((id: string) => api.delete(`/iam/role-assignments/${id}?organizationId=${org!.id}`), 'Role removed')
  if (!org) return <Empty>Create an organization first.</Empty>
  if (members.isError) return <ErrorState error={members.error} />
  if (!members.data) return <Skeleton />
  return (
    <>
      <Title>Users</Title>
      <form className="card mb-4 flex flex-wrap gap-2" onSubmit={e => invite.mutate(values(e))}>
        <input className="input max-w-xs" type="email" name="email" required placeholder="Email to invite" aria-label="Email" />
        <select className="input max-w-52" name="roleId" aria-label="Role">{roles.data?.map(r => <option key={r.id} value={r.id}>{r.name}</option>)}</select>
        <select className="input max-w-52" name="projectId" aria-label="Scope">
          <option value="">Whole organization</option>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}
        </select>
        <button className="btn" disabled={invite.isPending}>Send invitation</button>
      </form>
      <Table rows={members.data} rowKey={m => m.assignmentId ?? m.userId} columns={[
        { header: 'Name', value: m => m.displayName },
        { header: 'Email', value: m => m.email },
        { header: 'Role', value: m => m.role ?? 'No role' },
        { header: 'Scope', value: m => m.project ?? 'Organization' },
        { header: 'Actions', value: () => '', render: m => m.assignmentId && <Confirm label="Remove role" message={`Remove ${m.role} from ${m.email}?`} onConfirm={() => unassign.mutate(m.assignmentId!)} /> },
      ]} />
    </>
  )
}

export function Roles() {
  const { org } = useApp()
  const roles = useList<Role>(org && `/iam/roles?organizationId=${org.id}`)
  if (!org) return <Empty>Create an organization first.</Empty>
  if (roles.isError) return <ErrorState error={roles.error} />
  if (!roles.data) return <Skeleton />
  return (
    <>
      <Title>Roles</Title>
      <Table rows={roles.data} rowKey={r => r.id} columns={[
        { header: 'Role', value: r => r.name },
        { header: 'Type', value: r => (r.builtIn ? 'Built-in' : 'Custom') },
        { header: 'Permissions', value: r => r.permissions.split(',').join(', ') },
      ]} />
    </>
  )
}

export function Sessions() {
  const sessions = useList<Session>('/users/me/sessions')
  const nav = useNavigate()
  const revoke = useAction((id: string) => api.delete(`/users/me/sessions/${id}`), 'Session revoked')
  const all = useAction(async () => { await api.delete('/users/me/sessions'); nav('/login') }, 'Signed out everywhere')
  if (sessions.isError) return <ErrorState error={sessions.error} />
  if (!sessions.data) return <Skeleton />
  return (
    <>
      <Title action={<Confirm label="Sign out all devices" message="This also signs you out here." onConfirm={() => all.mutate(undefined)} />}>Sessions</Title>
      <Table rows={sessions.data} rowKey={s => s.id} columns={[
        { header: 'Device', value: s => s.userAgent ?? 'Unknown' },
        { header: 'IP address', value: s => s.ipAddress ?? '' },
        { header: 'Last refreshed', value: s => time(s.lastSeenAt) },
        { header: 'Actions', value: () => '', render: s => s.current ? <span className="text-slate-500">This session</span> : <button className="btn-ghost" onClick={() => revoke.mutate(s.id)}>Revoke</button> },
      ]} />
    </>
  )
}

export function AuditLogs() {
  const { org } = useApp()
  const [page, setPage] = useState(0)
  const logs = useList<Log>(org && `/organizations/${org.id}/audit-logs?page=${page}&size=50`)
  if (!org) return <Empty>Create an organization first.</Empty>
  if (logs.isError) return <ErrorState error={logs.error} />
  if (!logs.data) return <Skeleton />
  return (
    <>
      <Title action={<div className="flex gap-2">
        <button className="btn-ghost" disabled={page === 0} onClick={() => setPage(page - 1)}>Newer</button>
        <button className="btn-ghost" disabled={logs.data.length < 50} onClick={() => setPage(page + 1)}>Older</button>
      </div>}>Audit logs</Title>
      <Table rows={logs.data} rowKey={l => l.id} columns={[
        { header: 'Time', value: l => l.createdAt, render: l => time(l.createdAt) },
        { header: 'Actor', value: l => l.actorEmail ?? '' },
        { header: 'Action', value: l => l.action },
        { header: 'Result', value: l => l.result },
        { header: 'IP', value: l => l.ipAddress ?? '' },
      ]} />
    </>
  )
}

export function Settings() {
  const { me } = useApp()
  const profile = useAction((v: Record<string, string>) => api.patch('/users/me', v), 'Profile saved')
  const password = useAction((v: Record<string, string>) => api.post('/users/me/password', v), 'Password changed; other sessions signed out')
  const newOrg = useAction((v: Record<string, string>) => api.post('/organizations', v), 'Organization created')
  return (
    <>
      <Title>Settings</Title>
      <form className="card mb-4 max-w-md space-y-3" onSubmit={e => newOrg.mutate(values(e))}>
        <h2 className="font-medium">New organization</h2>
        <input className="input" name="name" required maxLength={100} placeholder="Organization name" aria-label="Organization name" />
        <button className="btn">Create</button>
      </form>
      <form className="card mb-4 max-w-md space-y-3" onSubmit={e => profile.mutate(values(e))}>
        <h2 className="font-medium">Profile</h2>
        <input className="input" name="displayName" defaultValue={me.displayName} required maxLength={100} aria-label="Display name" />
        <button className="btn">Save</button>
      </form>
      <form className="card max-w-md space-y-3" onSubmit={e => password.mutate(values(e))}>
        <h2 className="font-medium">Change password</h2>
        <input className="input" type="password" name="currentPassword" required autoComplete="current-password" placeholder="Current password" aria-label="Current password" />
        <input className="input" type="password" name="newPassword" required minLength={12} autoComplete="new-password" placeholder="New password (12+ characters)" aria-label="New password" />
        <button className="btn">Change password</button>
      </form>
    </>
  )
}
