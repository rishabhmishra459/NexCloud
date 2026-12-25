import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Bar, BarChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { Confirm, Empty, ErrorState, Skeleton, Table, Title } from '../components/ui'
import { useApp } from '../layouts/Layout'
import { api, get } from '../services/api'
import { Select, useAction, values } from './Console'

function useList<T>(url: string | undefined) {
  return useQuery({ queryKey: [url], queryFn: () => get<T[]>(url!), enabled: !!url, retry: false })
}
const NeedOrg = () => <Empty>Create an organization on the <Link className="underline" to="/">dashboard</Link> first.</Empty>
const time = (s: string) => new Date(s).toLocaleString()

// ---- Monitoring: Metrics ----

type MetricsData = {
  counts: Record<string, number>
  auditActivity: { bucket: string; success: number; failed: number }[]
  byProject: { project: string; vms: number; cpu: number; clusters: number; databases: number; buckets: number }[]
}

export function Metrics() {
  const { org } = useApp()
  const q = useQuery({ queryKey: ['metrics', org?.id], enabled: !!org, refetchInterval: 5000, queryFn: () => get<MetricsData>(`/monitoring/metrics?organizationId=${org!.id}`) })
  if (!org) return <NeedOrg />
  if (q.isError) return <ErrorState error={q.error} />
  if (!q.data) return <Skeleton />
  const c = q.data.counts
  return (
    <>
      <Title>Metrics</Title>
      <div className="mb-4 grid gap-4 sm:grid-cols-4">
        {[
          ['Virtual Machines', `${c.runningVms} / ${c.vmCount} running`],
          ['Allocated Compute', `${c.totalCpu} vCPU · ${c.totalMemoryGb} GB`],
          ['K8s Clusters / Nodes', `${c.clusterCount} / ${c.k8sNodes}`],
          ['Databases / Buckets', `${c.dbCount} / ${c.bucketCount}`],
        ].map(([label, val]) => (
          <div key={String(label)} className="card"><p className="text-sm text-slate-500">{label}</p><p className="mt-1 text-xl font-semibold">{val}</p></div>
        ))}
      </div>
      <div className="mb-4 grid gap-4 lg:grid-cols-2">
        <div className="card">
          <h2 className="mb-3 font-medium">API / Audit Activity (last 24h)</h2>
          {!q.data.auditActivity.length ? <p className="text-sm text-slate-500">No recent activity.</p> : (
            <ResponsiveContainer width="100%" height={220}>
              <BarChart data={q.data.auditActivity}><XAxis dataKey="bucket" fontSize={12} /><YAxis allowDecimals={false} fontSize={12} /><Tooltip /><Bar dataKey="success" fill="#0891b2" radius={[4, 4, 0, 0]} isAnimationActive={false} /><Bar dataKey="failed" fill="#e11d48" radius={[4, 4, 0, 0]} isAnimationActive={false} /></BarChart>
            </ResponsiveContainer>
          )}
        </div>
        <div className="card">
          <h2 className="mb-3 font-medium">Resources by Project</h2>
          {!q.data.byProject.length ? <p className="text-sm text-slate-500">No projects yet.</p> : (
            <ResponsiveContainer width="100%" height={220}>
              <BarChart data={q.data.byProject}><XAxis dataKey="project" fontSize={12} /><YAxis allowDecimals={false} fontSize={12} /><Tooltip /><Bar dataKey="vms" fill="#2563eb" radius={[4, 4, 0, 0]} isAnimationActive={false} /><Bar dataKey="clusters" fill="#7c3aed" radius={[4, 4, 0, 0]} isAnimationActive={false} /><Bar dataKey="databases" fill="#059669" radius={[4, 4, 0, 0]} isAnimationActive={false} /></BarChart>
            </ResponsiveContainer>
          )}
        </div>
      </div>
    </>
  )
}

// ---- Monitoring: Alerts ----

type AlertRule = { id: string; projectName?: string; name: string; metric: string; operator: string; threshold: number; severity: string; enabled: boolean; currentValue: number; state: string }

export function Alerts() {
  const { org, projects } = useApp()
  const list = useList<AlertRule>(org && `/monitoring/alerts?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/monitoring/alerts', {
    ...v, organizationId: org!.id, projectId: v.projectId || null, threshold: Number(v.threshold),
  }), 'Alert rule created')
  const toggle = useAction(({ id, enabled }: { id: string; enabled: boolean }) => api.patch(`/monitoring/alerts/${id}?organizationId=${org!.id}`, { enabled }), 'Alert updated')
  const del = useAction((id: string) => api.delete(`/monitoring/alerts/${id}?organizationId=${org!.id}`), 'Alert deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Alert Rules</Title>
      <form className="card mb-4 grid gap-2 sm:grid-cols-7" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
        <input className="input" name="name" required maxLength={100} placeholder="High VM count" aria-label="Rule name" />
        <select className="input" name="projectId" aria-label="Scope"><option value="">Organization</option>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
        <Select name="metric" options={['vm_count', 'running_vms', 'total_cpu', 'cluster_count', 'k8s_nodes', 'db_count', 'bucket_count', 'denied_events_24h', 'estimated_cost_usd']} />
        <Select name="operator" options={['>', '>=', '<', '<=', '==']} />
        <input className="input" name="threshold" type="number" step="0.01" defaultValue={5} required aria-label="Threshold" />
        <Select name="severity" options={['INFO', 'WARNING', 'CRITICAL']} />
        <button className="btn" disabled={create.isPending}>Add alert</button>
      </form>
      {!list.data.length ? <Empty>No alert rules configured yet.</Empty> : (
        <Table rows={list.data} rowKey={a => a.id} columns={[
          { header: 'Name', value: a => a.name },
          { header: 'Condition', value: a => `${a.metric} ${a.operator} ${a.threshold}` },
          { header: 'Current', value: a => String(a.currentValue) },
          { header: 'Severity', value: a => a.severity },
          { header: 'State', value: a => a.state, render: a => <span className={`rounded-full px-2 py-0.5 text-xs font-medium ${a.state === 'FIRING' ? 'bg-rose-100 text-rose-800 dark:bg-rose-950 dark:text-rose-300' : a.state === 'OK' ? 'bg-emerald-100 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-300' : 'bg-slate-200 text-slate-700 dark:bg-slate-800 dark:text-slate-300'}`}>{a.state}</span> },
          { header: 'Actions', value: () => '', render: a => (
            <div className="flex gap-1">
              <button className="btn-ghost" onClick={() => toggle.mutate({ id: a.id, enabled: !a.enabled })}>{a.enabled ? 'Mute' : 'Enable'}</button>
              <Confirm label="Delete" message={`Delete alert ${a.name}?`} onConfirm={() => del.mutate(a.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

// ---- Monitoring: Logs ----

type LogEntry = { id: string; timestamp: string; level: string; source: string; message: string; actor: string; result: string; correlationId?: string; ipAddress?: string }

export function Logs() {
  const { org } = useApp()
  const [level, setLevel] = useState('')
  const [q, setQ] = useState('')
  const list = useList<LogEntry>(org && `/monitoring/logs?organizationId=${org.id}&level=${level}&q=${encodeURIComponent(q)}`)
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title action={
        <div className="flex gap-2">
          <select className="input w-auto" value={level} onChange={e => setLevel(e.target.value)} aria-label="Level">
            <option value="">All levels</option><option value="INFO">INFO</option><option value="WARN">WARN</option><option value="ERROR">ERROR</option>
          </select>
          <input className="input w-52" value={q} onChange={e => setQ(e.target.value)} placeholder="Search logs…" aria-label="Search logs" />
        </div>
      }>Logs Explorer</Title>
      <Table rows={list.data} rowKey={l => l.id} columns={[
        { header: 'Time', value: l => l.timestamp, render: l => time(l.timestamp) },
        { header: 'Level', value: l => l.level },
        { header: 'Source', value: l => l.source },
        { header: 'Event', value: l => l.message },
        { header: 'Actor', value: l => l.actor },
        { header: 'IP', value: l => l.ipAddress ?? '' },
      ]} />
    </>
  )
}

// ---- Billing ----

type BillingOverviewData = { period: string; simulated: boolean; estimatedMonthlyUsd: number; lineCount: number; breakdown: { service: string; amountUsd: number }[] }

export function BillingOverview() {
  const { org } = useApp()
  const q = useQuery({ queryKey: ['billing-overview', org?.id], enabled: !!org, queryFn: () => get<BillingOverviewData>(`/billing/overview?organizationId=${org!.id}`) })
  if (!org) return <NeedOrg />
  if (q.isError) return <ErrorState error={q.error} />
  if (!q.data) return <Skeleton />
  const d = q.data
  return (
    <>
      <Title action={<Link className="btn" to="/billing/invoices">View invoices</Link>}>Billing Overview</Title>
      <p className="mb-4 rounded-lg border border-amber-300 bg-amber-50 p-3 text-sm text-amber-900 dark:border-amber-800 dark:bg-amber-950 dark:text-amber-200">
        Simulated estimates computed from your active resources. Nothing is actually billed.
      </p>
      <div className="mb-4 grid gap-4 sm:grid-cols-3">
        <div className="card"><p className="text-sm text-slate-500">Billing Period</p><p className="mt-1 text-2xl font-semibold">{d.period}</p></div>
        <div className="card"><p className="text-sm text-slate-500">Estimated Monthly Total</p><p className="mt-1 text-2xl font-semibold">${Number(d.estimatedMonthlyUsd).toFixed(2)}</p></div>
        <div className="card"><p className="text-sm text-slate-500">Billable Resources</p><p className="mt-1 text-2xl font-semibold">{d.lineCount}</p></div>
      </div>
      <div className="card">
        <h2 className="mb-3 font-medium">Cost by Service (USD / month)</h2>
        {!d.breakdown.length ? <p className="text-sm text-slate-500">No billable resources yet.</p> : (
          <ResponsiveContainer width="100%" height={240}>
            <BarChart data={d.breakdown}><XAxis dataKey="service" fontSize={12} /><YAxis fontSize={12} /><Tooltip /><Bar dataKey="amountUsd" fill="#0891b2" radius={[6, 6, 0, 0]} isAnimationActive={false} /></BarChart>
          </ResponsiveContainer>
        )}
      </div>
    </>
  )
}

type UsageLine = { service: string; project: string; resource: string; detail: string; quantity: string; estimatedMonthlyUsd: number }

export function BillingUsage() {
  const { org } = useApp()
  const list = useList<UsageLine>(org && `/billing/usage?organizationId=${org.id}`)
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Billing Usage</Title>
      {!list.data.length ? <Empty>No active resource usage.</Empty> : (
        <Table rows={list.data} rowKey={u => `${u.service}-${u.project}-${u.resource}`} columns={[
          { header: 'Service', value: u => u.service },
          { header: 'Project', value: u => u.project },
          { header: 'Resource', value: u => u.resource },
          { header: 'Detail', value: u => u.detail },
          { header: 'Quantity', value: u => u.quantity },
          { header: 'Est. Monthly', value: u => `$${Number(u.estimatedMonthlyUsd).toFixed(2)}` },
        ]} />
      )}
    </>
  )
}

type Budget = { id: string; projectName?: string; name: string; monthlyLimitUsd: number; alertThresholdPct: number; currentSpendUsd: number; percentUsed: number }

export function BillingBudgets() {
  const { org, projects } = useApp()
  const list = useList<Budget>(org && `/billing/budgets?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/billing/budgets', {
    organizationId: org!.id, projectId: v.projectId || null, name: v.name,
    monthlyLimitUsd: Number(v.monthlyLimitUsd), alertThresholdPct: Number(v.alertThresholdPct),
  }), 'Budget created')
  const del = useAction((id: string) => api.delete(`/billing/budgets/${id}?organizationId=${org!.id}`), 'Budget deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Budgets</Title>
      <form className="card mb-4 grid gap-2 sm:grid-cols-5" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
        <input className="input" name="name" required maxLength={100} placeholder="Monthly Cap" aria-label="Budget name" />
        <select className="input" name="projectId" aria-label="Scope"><option value="">Organization</option>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
        <input className="input" name="monthlyLimitUsd" type="number" min={1} step="0.01" defaultValue={250} required aria-label="Monthly limit USD" />
        <input className="input" name="alertThresholdPct" type="number" min={1} max={100} defaultValue={80} required aria-label="Alert threshold %" />
        <button className="btn" disabled={create.isPending}>Create budget</button>
      </form>
      {!list.data.length ? <Empty>No budgets defined yet.</Empty> : (
        <Table rows={list.data} rowKey={b => b.id} columns={[
          { header: 'Name', value: b => b.name },
          { header: 'Scope', value: b => b.projectName ?? 'Organization' },
          { header: 'Spend / Limit', value: b => `$${Number(b.currentSpendUsd).toFixed(2)} / $${Number(b.monthlyLimitUsd).toFixed(2)}` },
          { header: 'Used', value: b => `${b.percentUsed}% (alert at ${b.alertThresholdPct}%)` },
          { header: 'Actions', value: () => '', render: b => <Confirm label="Delete" message={`Delete budget ${b.name}?`} onConfirm={() => del.mutate(b.id)} /> },
        ]} />
      )}
    </>
  )
}

type Invoice = { id: string; invoiceNumber: string; periodLabel: string; amountUsd: number; status: string; lineItemsJson: string; createdAt: string }

export function BillingInvoices() {
  const { org } = useApp()
  const list = useList<Invoice>(org && `/billing/invoices?organizationId=${org.id}`)
  const generate = useAction(() => api.post('/billing/invoices/generate', { organizationId: org!.id }), 'Estimated invoice generated')
  const del = useAction((id: string) => api.delete(`/billing/invoices/${id}?organizationId=${org!.id}`), 'Invoice deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title action={<button className="btn" disabled={generate.isPending} onClick={() => generate.mutate(undefined)}>Generate invoice</button>}>Invoices</Title>
      {!list.data.length ? <Empty>No invoices generated yet.</Empty> : (
        <Table rows={list.data} rowKey={i => i.id} columns={[
          { header: 'Invoice #', value: i => i.invoiceNumber },
          { header: 'Period', value: i => i.periodLabel },
          { header: 'Amount', value: i => `$${Number(i.amountUsd).toFixed(2)}` },
          { header: 'Status', value: i => i.status },
          { header: 'Generated', value: i => time(i.createdAt) },
          { header: 'Actions', value: () => '', render: i => <Confirm label="Delete" message={`Delete invoice ${i.invoiceNumber}?`} onConfirm={() => del.mutate(i.id)} /> },
        ]} />
      )}
    </>
  )
}
