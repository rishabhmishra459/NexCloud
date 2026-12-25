import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { Bar, BarChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { Confirm, Empty, ErrorState, Skeleton, Table, Title, useToast } from '../components/ui'
import { useApp } from '../layouts/Layout'
import { api, errorText, get, type Instance, type Project } from '../services/api'

/** A mutation that refreshes data and reports the outcome. The server enforces permissions. */
function useAction<V>(fn: (v: V) => Promise<unknown>, done: string) {
  const client = useQueryClient()
  const toast = useToast()
  return useMutation({ mutationFn: fn, onSuccess: () => { toast(done); client.invalidateQueries() }, onError: e => toast(errorText(e)) })
}

const values = (e: FormEvent<HTMLFormElement>) => {
  e.preventDefault()
  return Object.fromEntries(new FormData(e.currentTarget)) as Record<string, string>
}

export function Dashboard() {
  const { org } = useApp()
  const create = useAction((name: string) => api.post('/organizations', { name }), 'Organization created')
  const summary = useQuery({ queryKey: ['summary', org?.id], enabled: !!org, refetchInterval: 5000,
    queryFn: () => get<{ projects: number; instancesByStatus: { status: string; count: number }[] }>(`/organizations/${org!.id}/summary`) })

  if (!org) return (
    <form className="card mx-auto max-w-md space-y-3" onSubmit={e => create.mutate(values(e).name)}>
      <h1 className="text-lg font-semibold">Create your first organization</h1>
      <input className="input" name="name" required maxLength={100} placeholder="Organization name" aria-label="Organization name" />
      <button className="btn" disabled={create.isPending}>Create organization</button>
    </form>)
  if (summary.isError) return <ErrorState error={summary.error} />
  if (!summary.data) return <Skeleton />

  const data = summary.data.instancesByStatus
  const total = data.reduce((n, d) => n + d.count, 0)
  return (
    <>
      <Title action={<Link className="btn" to="/projects">Manage projects</Link>}>Dashboard</Title>
      <div className="mb-4 grid gap-4 sm:grid-cols-3">
        {[['Projects', summary.data.projects], ['Virtual machines (simulated)', total], ['Running (simulated)', data.find(d => d.status === 'RUNNING')?.count ?? 0]].map(([label, n]) => (
          <div key={label} className="card"><p className="text-sm text-slate-500">{label}</p><p className="mt-1 text-3xl font-semibold">{n}</p></div>))}
      </div>
      <div className="card">
        <h2 className="mb-3 font-medium">Simulated VMs by status</h2>
        {total === 0 ? <p className="text-sm text-slate-500">No instances yet.</p> : (
          <ResponsiveContainer width="100%" height={220}>
            <BarChart data={data}><XAxis dataKey="status" fontSize={12} /><YAxis allowDecimals={false} fontSize={12} /><Tooltip /><Bar dataKey="count" fill="#0891b2" radius={[6, 6, 0, 0]} isAnimationActive={false} /></BarChart>
          </ResponsiveContainer>)}
      </div>
    </>
  )
}

export function Projects() {
  const { org, projects } = useApp()
  const create = useAction((v: Record<string, string>) => api.post('/projects', { ...v, organizationId: org!.id }), 'Project created')
  if (!org) return <Empty>Create an organization on the <Link className="underline" to="/">dashboard</Link> first.</Empty>
  return (
    <>
      <Title>Projects</Title>
      <form className="card mb-4 flex flex-wrap gap-2" onSubmit={e => { const form = e.currentTarget; create.mutate(values(e), { onSuccess: () => form.reset() }) }}>
        <input className="input max-w-xs" name="name" required maxLength={100} placeholder="New project name" aria-label="Project name" />
        <input className="input max-w-sm" name="description" maxLength={500} placeholder="Description (optional)" aria-label="Description" />
        <button className="btn" disabled={create.isPending}>Create project</button>
      </form>
      {!projects.length ? <Empty>No projects yet.</Empty> : (
        <Table rows={projects} rowKey={p => p.id} columns={[
          { header: 'Name', value: p => p.name, render: p => <Link className="text-blue-700 underline dark:text-cyan-400" to={`/projects/${p.id}`}>{p.name}</Link> },
          { header: 'Project ID', value: p => p.slug },
          { header: 'Status', value: p => p.status },
        ]} />)}
    </>
  )
}

/** Shows a project's details and virtual machines. */
export function ProjectPage() {
  const { id } = useParams()
  const nav = useNavigate()
  const project = useQuery({ queryKey: ['project', id], queryFn: () => get<Project>(`/projects/${id}`), retry: false })
  const list = useQuery({ queryKey: ['instances', id], queryFn: () => get<Instance[]>(`/projects/${id}/instances`), refetchInterval: 2000, retry: false })
  const base = `/projects/${id}/instances`
  const act = useAction(([method, url]: ['post' | 'delete', string]) => api[method](url), 'Request accepted')
  const create = useAction((v: Record<string, string>) => api.post(base, v), 'Provisioning simulated VM')
  const archive = useAction((archived: boolean) => api.patch(`/projects/${id}`, { archived }), 'Project updated')
  const remove = useAction(async () => { await api.delete(`/projects/${id}`); nav('/projects') }, 'Project deleted')
  const [selected, setSelected] = useState('')

  if (project.isError) return <ErrorState error={project.error} />
  if (!project.data) return <Skeleton />
  const p = project.data
  const detail = list.data?.find(i => i.id === selected)
  return (
    <>
      <Title action={<div className="flex gap-2">
        <button className="btn-ghost" onClick={() => archive.mutate(p.status !== 'ARCHIVED')}>{p.status === 'ARCHIVED' ? 'Restore' : 'Archive'}</button>
        <Confirm label="Delete project" message={`Delete "${p.name}"? This cannot be undone from the console.`} onConfirm={() => remove.mutate(undefined)} />
      </div>}>{p.name}</Title>
      <p className="mb-4 text-sm text-slate-500">{p.slug} · {p.status}{p.description && ` · ${p.description}`}</p>
      <p className="mb-4 rounded-lg border border-amber-300 bg-amber-50 p-3 text-sm text-amber-900 dark:border-amber-800 dark:bg-amber-950 dark:text-amber-200">
        Simulated compute: no real virtual machines are created and nothing is billed.
      </p>
      <form className="card mb-4 grid gap-2 sm:grid-cols-5" onSubmit={e => create.mutate(values(e))}>
        <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="vm-name" aria-label="Instance name" title="Lowercase letters, digits and hyphens" />
        <Select name="region" options={['sim-asia-1', 'sim-europe-1', 'sim-us-1']} />
        <Select name="machineType" options={['SMALL', 'MEDIUM', 'LARGE']} />
        <Select name="operatingSystem" options={['ubuntu-24.04', 'debian-13', 'rocky-9']} />
        <button className="btn" disabled={create.isPending || p.status !== 'ACTIVE'}>Create VM</button>
      </form>
      {list.isError ? <ErrorState error={list.error} /> : !list.data ? <Skeleton /> : !list.data.length ? <Empty>No virtual machines.</Empty> : (
        <Table rows={list.data} rowKey={i => i.id} columns={[
          { header: 'Name', value: i => i.name, render: i => <button className="cursor-pointer underline" onClick={() => setSelected(i.id)}>{i.name}</button> },
          { header: 'Status', value: i => i.status },
          { header: 'Size', value: i => `${i.cpu} vCPU / ${i.memoryMb / 1024} GB` },
          { header: 'Region', value: i => i.region },
          { header: 'Actions', value: () => '', render: i => (
            <div className="flex gap-1">
              <button className="btn-ghost" disabled={i.status !== 'STOPPED'} onClick={() => act.mutate(['post', `${base}/${i.id}/start`])}>Start</button>
              <button className="btn-ghost" disabled={i.status !== 'RUNNING'} onClick={() => act.mutate(['post', `${base}/${i.id}/stop`])}>Stop</button>
              <button className="btn-ghost" disabled={i.status !== 'RUNNING'} onClick={() => act.mutate(['post', `${base}/${i.id}/restart`])}>Restart</button>
              <Confirm label="Delete" message={`Delete ${i.name}?`} disabled={!['RUNNING', 'STOPPED', 'ERROR'].includes(i.status)} onConfirm={() => act.mutate(['delete', `${base}/${i.id}`])} />
            </div>) },
        ]} />)}
      {detail && (
        <dl className="card mt-4 grid grid-cols-2 gap-2 text-sm">
          {Object.entries(detail).map(([k, v]) => <div key={k}><dt className="text-slate-500">{k}</dt><dd className="break-all">{String(v)}</dd></div>)}
        </dl>)}
    </>
  )
}

export const Select = ({ name, options }: { name: string; options: string[] }) => (
  <select className="input" name={name} aria-label={name}>{options.map(o => <option key={o}>{o}</option>)}</select>
)
export { useAction, values }
