import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Confirm, Empty, ErrorState, Skeleton, Table, Title } from '../components/ui'
import { useApp } from '../layouts/Layout'
import { api, get } from '../services/api'
import { Select, useAction, values } from './Console'

function useList<T>(url: string | undefined, refetchInterval?: number) {
  return useQuery({ queryKey: [url], queryFn: () => get<T[]>(url!), enabled: !!url, retry: false, refetchInterval })
}

const SimBanner = ({ text }: { text: string }) => (
  <p className="mb-4 rounded-lg border border-amber-300 bg-amber-50 p-3 text-sm text-amber-900 dark:border-amber-800 dark:bg-amber-950 dark:text-amber-200">
    {text}
  </p>
)

const Badge = ({ text }: { text: string }) => {
  const tone = ['RUNNING', 'HEALTHY', 'READY', 'ACTIVE', 'ALLOW'].includes(text)
    ? 'bg-emerald-100 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-300'
    : ['STOPPED', 'PAUSED', 'DRAINING', 'DEPRECATED', 'DENY'].includes(text)
      ? 'bg-rose-100 text-rose-800 dark:bg-rose-950 dark:text-rose-300'
      : 'bg-sky-100 text-sky-800 dark:bg-sky-950 dark:text-sky-300'
  return <span className={`inline-block rounded-full px-2 py-0.5 text-xs font-medium ${tone}`}>{text}</span>
}

const NeedOrg = () => <Empty>Create an organization on the <Link className="underline" to="/">dashboard</Link> first.</Empty>
const NeedProject = () => <Empty><Link className="underline" to="/projects">Create a project</Link> first.</Empty>

// ---- Compute Engine ----

type AllInstance = {
  id: string; projectId: string; projectName: string; name: string; region: string
  machineType: string; cpu: number; memoryMb: number; operatingSystem: string; status: string
}

export function ComputeAll() {
  const { org, projects } = useApp()
  const list = useList<AllInstance>(org && `/compute/instances?organizationId=${org.id}`, 3000)
  const act = useAction(([method, url]: ['post' | 'delete', string]) => api[method](url), 'Request accepted')
  const create = useAction((v: Record<string, string>) => {
    const { projectId, ...body } = v
    return api.post(`/projects/${projectId}/instances`, body)
  }, 'Provisioning simulated VM')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Virtual Machines</Title>
      <SimBanner text="Simulated compute: VMs are persisted in PostgreSQL and transition through lifecycle states via async jobs. Nothing real is billed." />
      {!projects.length ? <NeedProject /> : (
        <form className="card mb-4 grid gap-2 sm:grid-cols-6" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input" name="projectId" aria-label="Project" required>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
          <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="vm-name" aria-label="Instance name" />
          <Select name="region" options={['sim-asia-1', 'sim-europe-1', 'sim-us-1']} />
          <Select name="machineType" options={['SMALL', 'MEDIUM', 'LARGE']} />
          <Select name="operatingSystem" options={['ubuntu-24.04', 'debian-13', 'rocky-9']} />
          <button className="btn" disabled={create.isPending}>Create VM</button>
        </form>
      )}
      {!list.data.length ? <Empty>No virtual machines across your projects yet.</Empty> : (
        <Table rows={list.data} rowKey={i => i.id} columns={[
          { header: 'Name', value: i => i.name, render: i => <Link className="text-blue-700 underline dark:text-cyan-400" to={`/projects/${i.projectId}`}>{i.name}</Link> },
          { header: 'Project', value: i => i.projectName },
          { header: 'Status', value: i => i.status, render: i => <Badge text={i.status} /> },
          { header: 'Size', value: i => `${i.cpu} vCPU / ${i.memoryMb / 1024} GB` },
          { header: 'OS', value: i => i.operatingSystem },
          { header: 'Region', value: i => i.region },
          { header: 'Actions', value: () => '', render: i => (
            <div className="flex gap-1">
              <button className="btn-ghost" disabled={i.status !== 'STOPPED'} onClick={() => act.mutate(['post', `/projects/${i.projectId}/instances/${i.id}/start`])}>Start</button>
              <button className="btn-ghost" disabled={i.status !== 'RUNNING'} onClick={() => act.mutate(['post', `/projects/${i.projectId}/instances/${i.id}/stop`])}>Stop</button>
              <button className="btn-ghost" disabled={i.status !== 'RUNNING'} onClick={() => act.mutate(['post', `/projects/${i.projectId}/instances/${i.id}/restart`])}>Restart</button>
              <Confirm label="Delete" message={`Delete ${i.name}?`} disabled={!['RUNNING', 'STOPPED', 'ERROR'].includes(i.status)} onConfirm={() => act.mutate(['delete', `/projects/${i.projectId}/instances/${i.id}`])} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

type Template = {
  id: string; name: string; description?: string; region: string
  machineType: string; cpu: number; memoryMb: number; operatingSystem: string; createdAt: string
}

export function InstanceTemplates() {
  const { org, projects } = useApp()
  const list = useList<Template>(org && `/compute/templates?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/compute/templates', { ...v, organizationId: org!.id }), 'Template created')
  const del = useAction((id: string) => api.delete(`/compute/templates/${id}?organizationId=${org!.id}`), 'Template deleted')
  const launch = useAction(({ t, projectId }: { t: Template; projectId: string }) =>
    api.post(`/projects/${projectId}/instances`, {
      name: `${t.name}-${Math.random().toString(36).slice(2, 6)}`,
      region: t.region, machineType: t.machineType, operatingSystem: t.operatingSystem,
    }), 'VM launched from template')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Instance Templates</Title>
      <form className="card mb-4 grid gap-2 sm:grid-cols-6" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
        <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="template-name" aria-label="Template name" />
        <input className="input" name="description" maxLength={300} placeholder="Description" aria-label="Description" />
        <Select name="region" options={['sim-asia-1', 'sim-europe-1', 'sim-us-1']} />
        <Select name="machineType" options={['SMALL', 'MEDIUM', 'LARGE']} />
        <Select name="operatingSystem" options={['ubuntu-24.04', 'debian-13', 'rocky-9']} />
        <button className="btn" disabled={create.isPending}>Create template</button>
      </form>
      {!list.data.length ? <Empty>No instance templates yet.</Empty> : (
        <Table rows={list.data} rowKey={t => t.id} columns={[
          { header: 'Name', value: t => t.name },
          { header: 'Machine', value: t => `${t.machineType} (${t.cpu} vCPU / ${t.memoryMb / 1024} GB)` },
          { header: 'Image', value: t => t.operatingSystem },
          { header: 'Region', value: t => t.region },
          { header: 'Actions', value: () => '', render: t => (
            <div className="flex gap-1">
              {projects[0] && <button className="btn-ghost" onClick={() => launch.mutate({ t, projectId: projects[0].id })}>Launch VM</button>}
              <Confirm label="Delete" message={`Delete template ${t.name}?`} onConfirm={() => del.mutate(t.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

type ImageItem = { id: string; name: string; osFamily: string; version: string; sizeGb: number; status: string; builtIn: boolean; description?: string }

export function Images() {
  const { org } = useApp()
  const q = useQuery({ queryKey: ['images', org?.id], enabled: !!org, queryFn: () => get<{ builtIn: ImageItem[]; custom: ImageItem[] }>(`/compute/images?organizationId=${org!.id}`) })
  const create = useAction((v: Record<string, string>) => api.post('/compute/images', { ...v, sizeGb: Number(v.sizeGb), organizationId: org!.id }), 'Custom image registered')
  const del = useAction((id: string) => api.delete(`/compute/images/${id}?organizationId=${org!.id}`), 'Image deleted')
  if (!org) return <NeedOrg />
  if (q.isError) return <ErrorState error={q.error} />
  if (!q.data) return <Skeleton />
  const rows = [...q.data.builtIn, ...q.data.custom]
  return (
    <>
      <Title>Images</Title>
      <form className="card mb-4 grid gap-2 sm:grid-cols-6" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
        <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="custom-image-name" aria-label="Image name" />
        <input className="input" name="osFamily" required maxLength={32} placeholder="OS family (e.g. Ubuntu)" aria-label="OS family" />
        <input className="input" name="version" required maxLength={32} placeholder="Version (e.g. 24.04)" aria-label="Version" />
        <input className="input" name="sizeGb" type="number" min={1} max={2000} defaultValue={20} required aria-label="Size GB" />
        <input className="input" name="description" maxLength={300} placeholder="Description" aria-label="Description" />
        <button className="btn" disabled={create.isPending}>Register image</button>
      </form>
      <Table rows={rows} rowKey={i => i.id} columns={[
        { header: 'Name', value: i => i.name },
        { header: 'OS Family', value: i => i.osFamily },
        { header: 'Version', value: i => i.version },
        { header: 'Size', value: i => `${i.sizeGb} GB` },
        { header: 'Type', value: i => (i.builtIn ? 'Public' : 'Custom') },
        { header: 'Status', value: i => i.status, render: i => <Badge text={i.status} /> },
        { header: 'Actions', value: () => '', render: i => i.builtIn ? <span className="text-xs text-slate-400">Built-in</span> : <Confirm label="Delete" message={`Delete image ${i.name}?`} onConfirm={() => del.mutate(i.id)} /> },
      ]} />
    </>
  )
}

// ---- Kubernetes ----

type Cluster = { id: string; projectId: string; projectName: string; name: string; region: string; version: string; nodeCount: number; nodeType: string; status: string; endpoint: string; workloadCount: number }

export function Clusters() {
  const { org, projects } = useApp()
  const list = useList<Cluster>(org && `/k8s/clusters?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/k8s/clusters', { ...v, nodeCount: Number(v.nodeCount) }), 'Cluster created')
  const patch = useAction(({ id, body }: { id: string; body: Record<string, unknown> }) => api.patch(`/k8s/clusters/${id}`, body), 'Cluster updated')
  const del = useAction((id: string) => api.delete(`/k8s/clusters/${id}`), 'Cluster deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Kubernetes Clusters</Title>
      <SimBanner text="Simulated Kubernetes control plane: cluster topology, scaling, and workloads are tracked in PostgreSQL." />
      {!projects.length ? <NeedProject /> : (
        <form className="card mb-4 grid gap-2 sm:grid-cols-7" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input" name="projectId" aria-label="Project" required>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
          <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="prod-cluster" aria-label="Cluster name" />
          <Select name="region" options={['sim-asia-1', 'sim-europe-1', 'sim-us-1']} />
          <Select name="version" options={['1.31', '1.30', '1.29']} />
          <input className="input" name="nodeCount" type="number" min={1} max={50} defaultValue={3} required aria-label="Node count" />
          <Select name="nodeType" options={['SMALL', 'MEDIUM', 'LARGE']} />
          <button className="btn" disabled={create.isPending}>Create cluster</button>
        </form>
      )}
      {!list.data.length ? <Empty>No Kubernetes clusters yet.</Empty> : (
        <Table rows={list.data} rowKey={c => c.id} columns={[
          { header: 'Name', value: c => c.name },
          { header: 'Project', value: c => c.projectName },
          { header: 'Version', value: c => c.version },
          { header: 'Nodes', value: c => `${c.nodeCount} × ${c.nodeType}` },
          { header: 'Workloads', value: c => String(c.workloadCount) },
          { header: 'Status', value: c => c.status, render: c => <Badge text={c.status} /> },
          { header: 'Actions', value: () => '', render: c => (
            <div className="flex gap-1">
              <button className="btn-ghost" onClick={() => patch.mutate({ id: c.id, body: { nodeCount: c.nodeCount + 1 } })}>+1 Node</button>
              <button className="btn-ghost" onClick={() => patch.mutate({ id: c.id, body: { status: c.status === 'RUNNING' ? 'STOPPED' : 'RUNNING' } })}>{c.status === 'RUNNING' ? 'Stop' : 'Start'}</button>
              <Confirm label="Delete" message={`Delete cluster ${c.name}?`} onConfirm={() => del.mutate(c.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

type Workload = { id: string; clusterId: string; clusterName: string; namespace: string; name: string; kind: string; image: string; replicas: number; status: string }

export function Workloads() {
  const { org } = useApp()
  const clusters = useList<Cluster>(org && `/k8s/clusters?organizationId=${org.id}`)
  const list = useList<Workload>(org && `/k8s/workloads?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/k8s/workloads', { ...v, replicas: Number(v.replicas) }), 'Workload deployed')
  const scale = useAction(({ id, replicas }: { id: string; replicas: number }) => api.patch(`/k8s/workloads/${id}`, { replicas }), 'Workload scaled')
  const del = useAction((id: string) => api.delete(`/k8s/workloads/${id}`), 'Workload deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data || !clusters.data) return <Skeleton />
  return (
    <>
      <Title>Kubernetes Workloads</Title>
      {!clusters.data.length ? <Empty>Create a cluster under <Link className="underline" to="/clusters">Clusters</Link> first.</Empty> : (
        <form className="card mb-4 grid gap-2 sm:grid-cols-7" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input" name="clusterId" aria-label="Cluster" required>{clusters.data.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}</select>
          <input className="input" name="namespace" defaultValue="default" required pattern="[a-z0-9]([a-z0-9\-]{0,61}[a-z0-9])?" aria-label="Namespace" />
          <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="api-server" aria-label="Workload name" />
          <Select name="kind" options={['Deployment', 'StatefulSet', 'DaemonSet', 'Job']} />
          <input className="input" name="image" defaultValue="nginx:1.27-alpine" required aria-label="Container image" />
          <input className="input" name="replicas" type="number" min={0} max={100} defaultValue={2} required aria-label="Replicas" />
          <button className="btn" disabled={create.isPending}>Deploy</button>
        </form>
      )}
      {!list.data.length ? <Empty>No workloads deployed yet.</Empty> : (
        <Table rows={list.data} rowKey={w => w.id} columns={[
          { header: 'Name', value: w => w.name },
          { header: 'Cluster', value: w => w.clusterName },
          { header: 'Namespace', value: w => w.namespace },
          { header: 'Kind', value: w => w.kind },
          { header: 'Image', value: w => w.image },
          { header: 'Replicas', value: w => String(w.replicas) },
          { header: 'Status', value: w => w.status, render: w => <Badge text={w.status} /> },
          { header: 'Actions', value: () => '', render: w => (
            <div className="flex gap-1">
              <button className="btn-ghost" onClick={() => scale.mutate({ id: w.id, replicas: w.replicas + 1 })}>+1</button>
              <button className="btn-ghost" disabled={w.replicas === 0} onClick={() => scale.mutate({ id: w.id, replicas: Math.max(0, w.replicas - 1) })}>-1</button>
              <Confirm label="Delete" message={`Delete workload ${w.name}?`} onConfirm={() => del.mutate(w.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

// ---- Storage ----

type Bucket = { id: string; projectId: string; projectName: string; name: string; region: string; storageClass: string; versioning: boolean; publicAccess: boolean; objectCount: number; totalBytes: number }

export function Buckets() {
  const { org, projects } = useApp()
  const list = useList<Bucket>(org && `/storage/buckets?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/storage/buckets', {
    projectId: v.projectId, name: v.name, region: v.region, storageClass: v.storageClass,
    versioning: v.versioning === 'on', publicAccess: v.publicAccess === 'on',
  }), 'Bucket created')
  const patch = useAction(({ id, body }: { id: string; body: Record<string, unknown> }) => api.patch(`/storage/buckets/${id}`, body), 'Bucket updated')
  const del = useAction((id: string) => api.delete(`/storage/buckets/${id}`), 'Bucket deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Storage Buckets</Title>
      <SimBanner text="Simulated object storage: bucket metadata and object previews are stored in PostgreSQL." />
      {!projects.length ? <NeedProject /> : (
        <form className="card mb-4 flex flex-wrap items-center gap-2" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input max-w-44" name="projectId" aria-label="Project" required>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
          <input className="input max-w-48" name="name" required pattern="[a-z0-9]([a-z0-9\-]{1,61}[a-z0-9])?" placeholder="my-app-assets" aria-label="Bucket name" />
          <div className="w-36"><Select name="region" options={['sim-asia-1', 'sim-europe-1', 'sim-us-1']} /></div>
          <div className="w-36"><Select name="storageClass" options={['STANDARD', 'NEARLINE', 'COLDLINE']} /></div>
          <label className="flex items-center gap-1.5 text-sm"><input type="checkbox" name="versioning" /> Versioning</label>
          <label className="flex items-center gap-1.5 text-sm"><input type="checkbox" name="publicAccess" /> Public</label>
          <button className="btn" disabled={create.isPending}>Create bucket</button>
        </form>
      )}
      {!list.data.length ? <Empty>No buckets created yet.</Empty> : (
        <Table rows={list.data} rowKey={b => b.id} columns={[
          { header: 'Name', value: b => b.name },
          { header: 'Project', value: b => b.projectName },
          { header: 'Region', value: b => b.region },
          { header: 'Class', value: b => b.storageClass },
          { header: 'Objects', value: b => `${b.objectCount} (${b.totalBytes} B)` },
          { header: 'Access', value: b => (b.publicAccess ? 'Public' : 'Private'), render: b => <Badge text={b.publicAccess ? 'DENY' : 'ALLOW'} /> },
          { header: 'Actions', value: () => '', render: b => (
            <div className="flex gap-1">
              <button className="btn-ghost" onClick={() => patch.mutate({ id: b.id, body: { publicAccess: !b.publicAccess } })}>{b.publicAccess ? 'Make private' : 'Make public'}</button>
              <button className="btn-ghost" onClick={() => patch.mutate({ id: b.id, body: { versioning: !b.versioning } })}>{b.versioning ? 'Disable ver.' : 'Enable ver.'}</button>
              <Confirm label="Delete" message={`Delete bucket ${b.name} and all its objects?`} onConfirm={() => del.mutate(b.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

type StoredObject = { id: string; bucketId: string; bucketName: string; objectKey: string; contentType: string; sizeBytes: number; contentPreview?: string; etag: string; createdAt: string }

export function Objects() {
  const { org } = useApp()
  const buckets = useList<Bucket>(org && `/storage/buckets?organizationId=${org.id}`)
  const [filterBucket, setFilterBucket] = useState('')
  const list = useList<StoredObject>(org && `/storage/objects?organizationId=${org.id}${filterBucket ? `&bucketId=${filterBucket}` : ''}`)
  const [preview, setPreview] = useState<StoredObject | null>(null)
  const create = useAction((v: Record<string, string>) => api.post('/storage/objects', v), 'Object uploaded')
  const del = useAction((id: string) => api.delete(`/storage/objects/${id}`), 'Object deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data || !buckets.data) return <Skeleton />
  return (
    <>
      <Title action={
        <select className="input w-auto" value={filterBucket} onChange={e => setFilterBucket(e.target.value)} aria-label="Filter bucket">
          <option value="">All buckets</option>
          {buckets.data.map(b => <option key={b.id} value={b.id}>{b.name}</option>)}
        </select>
      }>Storage Objects</Title>
      {!buckets.data.length ? <Empty>Create a bucket under <Link className="underline" to="/buckets">Buckets</Link> first.</Empty> : (
        <form className="card mb-4 space-y-2" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <div className="grid gap-2 sm:grid-cols-3">
            <select className="input" name="bucketId" aria-label="Bucket" required>{buckets.data.map(b => <option key={b.id} value={b.id}>{b.name}</option>)}</select>
            <input className="input" name="objectKey" required maxLength={255} placeholder="path/to/file.json" aria-label="Object key" />
            <input className="input" name="contentType" defaultValue="text/plain" required maxLength={100} aria-label="Content type" />
          </div>
          <textarea className="input h-20" name="content" placeholder="Object content (text, JSON, config, etc.)" aria-label="Content" />
          <button className="btn" disabled={create.isPending}>Upload object</button>
        </form>
      )}
      {!list.data.length ? <Empty>No objects stored yet.</Empty> : (
        <Table rows={list.data} rowKey={o => o.id} columns={[
          { header: 'Key', value: o => o.objectKey, render: o => <button className="cursor-pointer text-blue-700 underline dark:text-cyan-400" onClick={() => setPreview(o)}>{o.objectKey}</button> },
          { header: 'Bucket', value: o => o.bucketName },
          { header: 'Type', value: o => o.contentType },
          { header: 'Size', value: o => `${o.sizeBytes} B` },
          { header: 'ETag', value: o => o.etag },
          { header: 'Actions', value: () => '', render: o => <Confirm label="Delete" message={`Delete ${o.objectKey}?`} onConfirm={() => del.mutate(o.id)} /> },
        ]} />
      )}
      {preview && (
        <div className="card mt-4">
          <div className="mb-2 flex items-center justify-between">
            <h2 className="font-medium">{preview.bucketName} / {preview.objectKey}</h2>
            <button className="btn-ghost" onClick={() => setPreview(null)}>Close</button>
          </div>
          <pre className="max-h-64 overflow-auto rounded-lg bg-slate-100 p-3 text-xs dark:bg-slate-800">{preview.contentPreview || '(empty)'}</pre>
        </div>
      )}
    </>
  )
}

// ---- Networking ----

type Network = { id: string; projectName: string; name: string; cidr: string; region: string; routingMode: string; subnetCount: number; ruleCount: number }

export function VirtualNetworks() {
  const { org, projects } = useApp()
  const list = useList<Network>(org && `/networking/networks?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/networking/networks', v), 'VPC network created')
  const del = useAction((id: string) => api.delete(`/networking/networks/${id}`), 'VPC deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Virtual Networks (VPC)</Title>
      {!projects.length ? <NeedProject /> : (
        <form className="card mb-4 grid gap-2 sm:grid-cols-6" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input" name="projectId" aria-label="Project" required>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
          <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="prod-vpc" aria-label="VPC name" />
          <input className="input" name="cidr" defaultValue="10.0.0.0/16" required aria-label="CIDR" />
          <Select name="region" options={['sim-asia-1', 'sim-europe-1', 'sim-us-1']} />
          <Select name="routingMode" options={['REGIONAL', 'GLOBAL']} />
          <button className="btn" disabled={create.isPending}>Create VPC</button>
        </form>
      )}
      {!list.data.length ? <Empty>No virtual networks yet.</Empty> : (
        <Table rows={list.data} rowKey={n => n.id} columns={[
          { header: 'Name', value: n => n.name },
          { header: 'Project', value: n => n.projectName },
          { header: 'CIDR', value: n => n.cidr },
          { header: 'Region', value: n => n.region },
          { header: 'Routing', value: n => n.routingMode },
          { header: 'Subnets', value: n => String(n.subnetCount) },
          { header: 'Rules', value: n => String(n.ruleCount) },
          { header: 'Actions', value: () => '', render: n => <Confirm label="Delete" message={`Delete VPC ${n.name}?`} onConfirm={() => del.mutate(n.id)} /> },
        ]} />
      )}
    </>
  )
}

type Subnet = { id: string; networkName: string; name: string; cidr: string; region: string; privateAccess: boolean }

export function Subnets() {
  const { org } = useApp()
  const networks = useList<Network>(org && `/networking/networks?organizationId=${org.id}`)
  const list = useList<Subnet>(org && `/networking/subnets?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/networking/subnets', { ...v, privateAccess: v.privateAccess === 'on' }), 'Subnet created')
  const del = useAction((id: string) => api.delete(`/networking/subnets/${id}`), 'Subnet deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data || !networks.data) return <Skeleton />
  return (
    <>
      <Title>Subnets</Title>
      {!networks.data.length ? <Empty>Create a VPC under <Link className="underline" to="/networks">Virtual Networks</Link> first.</Empty> : (
        <form className="card mb-4 flex flex-wrap items-center gap-2" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input max-w-44" name="networkId" aria-label="VPC" required>{networks.data.map(n => <option key={n.id} value={n.id}>{n.name}</option>)}</select>
          <input className="input max-w-44" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="app-subnet" aria-label="Subnet name" />
          <input className="input max-w-40" name="cidr" defaultValue="10.0.1.0/24" required aria-label="CIDR" />
          <div className="w-36"><Select name="region" options={['sim-asia-1', 'sim-europe-1', 'sim-us-1']} /></div>
          <label className="flex items-center gap-1.5 text-sm"><input type="checkbox" name="privateAccess" defaultChecked /> Private access</label>
          <button className="btn" disabled={create.isPending}>Create subnet</button>
        </form>
      )}
      {!list.data.length ? <Empty>No subnets created yet.</Empty> : (
        <Table rows={list.data} rowKey={s => s.id} columns={[
          { header: 'Name', value: s => s.name },
          { header: 'VPC', value: s => s.networkName },
          { header: 'CIDR', value: s => s.cidr },
          { header: 'Region', value: s => s.region },
          { header: 'Private Access', value: s => (s.privateAccess ? 'Enabled' : 'Disabled') },
          { header: 'Actions', value: () => '', render: s => <Confirm label="Delete" message={`Delete subnet ${s.name}?`} onConfirm={() => del.mutate(s.id)} /> },
        ]} />
      )}
    </>
  )
}

type FirewallRule = { id: string; networkName: string; name: string; direction: string; action: string; protocol: string; portRange: string; sourceCidr: string; priority: number; enabled: boolean }

export function FirewallRules() {
  const { org } = useApp()
  const networks = useList<Network>(org && `/networking/networks?organizationId=${org.id}`)
  const list = useList<FirewallRule>(org && `/networking/firewall-rules?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/networking/firewall-rules', { ...v, priority: Number(v.priority) }), 'Firewall rule created')
  const toggle = useAction(({ id, enabled }: { id: string; enabled: boolean }) => api.patch(`/networking/firewall-rules/${id}`, { enabled }), 'Rule updated')
  const del = useAction((id: string) => api.delete(`/networking/firewall-rules/${id}`), 'Rule deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data || !networks.data) return <Skeleton />
  return (
    <>
      <Title>Firewall Rules</Title>
      {!networks.data.length ? <Empty>Create a VPC under <Link className="underline" to="/networks">Virtual Networks</Link> first.</Empty> : (
        <form className="card mb-4 grid gap-2 sm:grid-cols-9" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input" name="networkId" aria-label="VPC" required>{networks.data.map(n => <option key={n.id} value={n.id}>{n.name}</option>)}</select>
          <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="allow-https" aria-label="Rule name" />
          <Select name="direction" options={['INGRESS', 'EGRESS']} />
          <Select name="action" options={['ALLOW', 'DENY']} />
          <Select name="protocol" options={['TCP', 'UDP', 'ICMP', 'ALL']} />
          <input className="input" name="portRange" defaultValue="443" required aria-label="Ports" />
          <input className="input" name="sourceCidr" defaultValue="0.0.0.0/0" required aria-label="Source CIDR" />
          <input className="input" name="priority" type="number" min={0} max={65535} defaultValue={1000} required aria-label="Priority" />
          <button className="btn" disabled={create.isPending}>Add rule</button>
        </form>
      )}
      {!list.data.length ? <Empty>No firewall rules yet.</Empty> : (
        <Table rows={list.data} rowKey={r => r.id} columns={[
          { header: 'Priority', value: r => String(r.priority) },
          { header: 'Name', value: r => r.name },
          { header: 'VPC', value: r => r.networkName },
          { header: 'Direction', value: r => r.direction },
          { header: 'Action', value: r => r.action, render: r => <Badge text={r.action} /> },
          { header: 'Protocol/Port', value: r => `${r.protocol}:${r.portRange}` },
          { header: 'Source CIDR', value: r => r.sourceCidr },
          { header: 'State', value: r => (r.enabled ? 'Enabled' : 'Disabled') },
          { header: 'Actions', value: () => '', render: r => (
            <div className="flex gap-1">
              <button className="btn-ghost" onClick={() => toggle.mutate({ id: r.id, enabled: !r.enabled })}>{r.enabled ? 'Disable' : 'Enable'}</button>
              <Confirm label="Delete" message={`Delete rule ${r.name}?`} onConfirm={() => del.mutate(r.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

type LoadBalancer = { id: string; projectName: string; networkName?: string; name: string; protocol: string; port: number; targetPool: string; ipAddress: string; status: string }

export function LoadBalancers() {
  const { org, projects } = useApp()
  const networks = useList<Network>(org && `/networking/networks?organizationId=${org.id}`)
  const list = useList<LoadBalancer>(org && `/networking/load-balancers?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/networking/load-balancers', { ...v, port: Number(v.port), networkId: v.networkId || null }), 'Load balancer created')
  const patch = useAction(({ id, status }: { id: string; status: string }) => api.patch(`/networking/load-balancers/${id}`, { status }), 'Load balancer updated')
  const del = useAction((id: string) => api.delete(`/networking/load-balancers/${id}`), 'Load balancer deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Load Balancers</Title>
      {!projects.length ? <NeedProject /> : (
        <form className="card mb-4 grid gap-2 sm:grid-cols-7" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input" name="projectId" aria-label="Project" required>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
          <select className="input" name="networkId" aria-label="VPC"><option value="">No VPC</option>{networks.data?.map(n => <option key={n.id} value={n.id}>{n.name}</option>)}</select>
          <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="edge-lb" aria-label="Name" />
          <Select name="protocol" options={['HTTPS', 'HTTP', 'TCP']} />
          <input className="input" name="port" type="number" min={1} max={65535} defaultValue={443} required aria-label="Port" />
          <input className="input" name="targetPool" required placeholder="web-pool" aria-label="Target pool" />
          <button className="btn" disabled={create.isPending}>Create LB</button>
        </form>
      )}
      {!list.data.length ? <Empty>No load balancers yet.</Empty> : (
        <Table rows={list.data} rowKey={l => l.id} columns={[
          { header: 'Name', value: l => l.name },
          { header: 'Project', value: l => l.projectName },
          { header: 'IP Address', value: l => l.ipAddress },
          { header: 'Listener', value: l => `${l.protocol}:${l.port}` },
          { header: 'Target Pool', value: l => l.targetPool },
          { header: 'Status', value: l => l.status, render: l => <Badge text={l.status} /> },
          { header: 'Actions', value: () => '', render: l => (
            <div className="flex gap-1">
              <button className="btn-ghost" onClick={() => patch.mutate({ id: l.id, status: l.status === 'ACTIVE' ? 'DRAINING' : 'ACTIVE' })}>{l.status === 'ACTIVE' ? 'Drain' : 'Activate'}</button>
              <Confirm label="Delete" message={`Delete load balancer ${l.name}?`} onConfirm={() => del.mutate(l.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}

// ---- Databases ----

type DatabaseInstance = { id: string; projectName: string; name: string; engine: string; tier: string; region: string; storageGb: number; status: string; endpoint: string }

export function Databases() {
  const { org, projects } = useApp()
  const list = useList<DatabaseInstance>(org && `/databases?organizationId=${org.id}`)
  const create = useAction((v: Record<string, string>) => api.post('/databases', { ...v, storageGb: Number(v.storageGb) }), 'Database provisioned')
  const patch = useAction(({ id, status }: { id: string; status: string }) => api.patch(`/databases/${id}`, { status }), 'Database updated')
  const del = useAction((id: string) => api.delete(`/databases/${id}`), 'Database deleted')
  if (!org) return <NeedOrg />
  if (list.isError) return <ErrorState error={list.error} />
  if (!list.data) return <Skeleton />
  return (
    <>
      <Title>Database Instances</Title>
      <SimBanner text="Simulated managed databases: engine metadata and endpoints are stored in PostgreSQL." />
      {!projects.length ? <NeedProject /> : (
        <form className="card mb-4 grid gap-2 sm:grid-cols-7" onSubmit={e => { const f = e.currentTarget; create.mutate(values(e), { onSuccess: () => f.reset() }) }}>
          <select className="input" name="projectId" aria-label="Project" required>{projects.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}</select>
          <input className="input" name="name" required pattern="[a-z]([a-z0-9\-]{0,61}[a-z0-9])?" placeholder="primary-db" aria-label="Database name" />
          <Select name="engine" options={['PostgreSQL 16', 'MySQL 8.4', 'Redis 7']} />
          <Select name="tier" options={['db-small', 'db-medium', 'db-large']} />
          <Select name="region" options={['sim-asia-1', 'sim-europe-1', 'sim-us-1']} />
          <input className="input" name="storageGb" type="number" min={10} max={10000} defaultValue={50} required aria-label="Storage GB" />
          <button className="btn" disabled={create.isPending}>Provision</button>
        </form>
      )}
      {!list.data.length ? <Empty>No managed databases yet.</Empty> : (
        <Table rows={list.data} rowKey={d => d.id} columns={[
          { header: 'Name', value: d => d.name },
          { header: 'Project', value: d => d.projectName },
          { header: 'Engine', value: d => d.engine },
          { header: 'Tier', value: d => d.tier },
          { header: 'Storage', value: d => `${d.storageGb} GB` },
          { header: 'Endpoint', value: d => d.endpoint },
          { header: 'Status', value: d => d.status, render: d => <Badge text={d.status} /> },
          { header: 'Actions', value: () => '', render: d => (
            <div className="flex gap-1">
              <button className="btn-ghost" onClick={() => patch.mutate({ id: d.id, status: d.status === 'RUNNING' ? 'STOPPED' : 'RUNNING' })}>{d.status === 'RUNNING' ? 'Stop' : 'Start'}</button>
              <Confirm label="Delete" message={`Delete database ${d.name}?`} onConfirm={() => del.mutate(d.id)} />
            </div>
          ) },
        ]} />
      )}
    </>
  )
}
