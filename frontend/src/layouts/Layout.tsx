import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Menu, Moon, PanelLeft, Search, Sun } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link, NavLink, Navigate, Outlet, useLocation, useNavigate, useOutletContext } from 'react-router-dom'
import { ErrorState, Logo, Skeleton } from '../components/ui'
import { api, get, type Me, type Org, type Project } from '../services/api'
import { navigation, allLinks } from '../routes/navigation'

export type Ctx = { me: Me; org?: Org; orgs: Org[]; projects: Project[] }
export const useApp = () => useOutletContext<Ctx>()

export default function Layout() {
  const nav = useNavigate()
  const { pathname } = useLocation()
  const client = useQueryClient()
  const [collapsed, setCollapsed] = useState(false)
  const [drawer, setDrawer] = useState(false)
  const [dark, setDark] = useState(() => localStorage.getItem('theme') === 'dark')
  const [orgId, setOrgId] = useState(() => localStorage.getItem('org') ?? '')
  const [query, setQuery] = useState('')
  const palette = useRef<HTMLDialogElement>(null)

  const me = useQuery({ queryKey: ['me'], queryFn: () => get<Me>('/users/me'), retry: false })
  const orgs = useQuery({ queryKey: ['orgs'], queryFn: () => get<Org[]>('/organizations'), enabled: !!me.data })
  const org = orgs.data?.find(o => o.id === orgId) ?? orgs.data?.[0]
  const projects = useQuery({ queryKey: ['projects', org?.id], queryFn: () => get<Project[]>(`/projects?organizationId=${org!.id}`), enabled: !!org })

  useEffect(() => { document.documentElement.classList.toggle('dark', dark); localStorage.setItem('theme', dark ? 'dark' : 'light') }, [dark])
  useEffect(() => { setDrawer(false) }, [pathname])
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); setQuery(''); palette.current?.showModal() }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  if (me.isError) {
    const status = (me.error as { response?: { status: number } }).response?.status
    return status === 401 ? <Navigate to="/login" replace /> : <ErrorState error={me.error} />
  }
  if (!me.data || orgs.isLoading) return <div className="p-8"><Skeleton /></div>
  if (orgs.isError) return <ErrorState error={orgs.error} />

  const results = [
    ...allLinks.map(l => ({ label: l.label, to: l.to })),
    ...(projects.data ?? []).map(p => ({ label: `Project: ${p.name}`, to: `/projects/${p.id}` })),
  ].filter(r => r.label.toLowerCase().includes(query.toLowerCase())).slice(0, 10)
  const open = (to: string) => { palette.current?.close(); nav(to) }
  const signOut = async () => { await api.post('/auth/logout'); client.clear(); nav('/login') }

  return (
    <div className="flex min-h-screen">
      {drawer && <button aria-label="Close menu" className="fixed inset-0 z-20 bg-black/40 md:hidden" onClick={() => setDrawer(false)} />}
      <aside className={`${drawer ? 'fixed inset-y-0 z-30 block' : 'hidden'} ${collapsed ? 'md:hidden' : 'md:block'} w-60 shrink-0 overflow-y-auto border-r border-slate-200 bg-white p-3 md:sticky md:top-0 md:h-screen dark:border-slate-800 dark:bg-slate-900`}>
        <Link to="/" className="mb-4 block px-2"><Logo /></Link>
        <nav aria-label="Main">
          {navigation.map(item => (
            <div key={item.label}>
              {item.to
                ? <NavLink end to={item.to} className={linkClass}>{item.label}</NavLink>
                : <p className="mt-3 mb-1 px-2 text-xs font-semibold tracking-wide text-slate-400 uppercase">{item.label}</p>}
              {item.children?.map(c => <NavLink key={c.to} to={c.to} className={linkClass}>{c.label}{c.soon && <span className="text-[10px] text-slate-400">Soon</span>}</NavLink>)}
            </div>))}
        </nav>
      </aside>
      <div className="min-w-0 flex-1">
        <header className="sticky top-0 z-10 flex flex-wrap items-center gap-2 border-b border-slate-200 bg-white/90 px-4 py-2.5 backdrop-blur dark:border-slate-800 dark:bg-slate-900/90">
          <button className="btn-ghost md:hidden" aria-label="Open menu" onClick={() => setDrawer(true)}><Menu size={16} /></button>
          <button className="btn-ghost hidden md:inline-flex" aria-label="Toggle sidebar" onClick={() => setCollapsed(!collapsed)}><PanelLeft size={16} /></button>
          {orgs.data!.length > 0 && (
            <select className="input w-auto" aria-label="Organization" value={org?.id} onChange={e => { setOrgId(e.target.value); localStorage.setItem('org', e.target.value); nav('/') }}>
              {orgs.data!.map(o => <option key={o.id} value={o.id}>{o.name}</option>)}
            </select>)}
          {!!projects.data?.length && (
            <select className="input w-auto" aria-label="Project" value={projects.data.find(p => pathname.includes(p.id))?.id ?? ''} onChange={e => nav(`/projects/${e.target.value}`)}>
              <option value="" disabled>Select project</option>
              {projects.data.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select>)}
          <div className="ml-auto flex items-center gap-2">
            <button className="btn-ghost" onClick={() => { setQuery(''); palette.current?.showModal() }}><Search size={16} /><span className="hidden sm:inline">Search (Ctrl+K)</span></button>
            <button className="btn-ghost" aria-label="Toggle theme" onClick={() => setDark(!dark)}>{dark ? <Sun size={16} /> : <Moon size={16} />}</button>
            <details className="relative">
              <summary className="btn-ghost list-none">{me.data.displayName}</summary>
              <div className="card absolute right-0 mt-2 w-56 space-y-2 p-3 text-sm">
                <p className="truncate text-slate-500">{me.data.email}</p>
                <Link className="block hover:underline" to="/settings">Settings</Link>
                <button className="btn-ghost w-full" onClick={signOut}>Sign out</button>
              </div>
            </details>
          </div>
        </header>
        <main className="mx-auto max-w-6xl p-4 sm:p-6">
          <p className="mb-2 text-xs text-slate-500" aria-label="Breadcrumb">
            <Link to="/">Home</Link>
            {pathname.split('/').filter(Boolean).map(part => ` / ${projects.data?.find(p => p.id === part)?.name ?? part.replace(/-/g, ' ')}`)}
          </p>
          <Outlet context={{ me: me.data, org, orgs: orgs.data!, projects: projects.data ?? [] } satisfies Ctx} />
        </main>
      </div>
      <dialog ref={palette} className="card mx-auto mt-24 w-[min(92vw,32rem)] p-3 text-inherit backdrop:bg-black/40">
        <input autoFocus className="input" placeholder="Search pages and projects" aria-label="Search" value={query}
          onChange={e => setQuery(e.target.value)} onKeyDown={e => { if (e.key === 'Enter' && results[0]) open(results[0].to) }} />
        <ul className="mt-2">
          {results.map(r => <li key={r.to}><button className="w-full cursor-pointer rounded-md px-3 py-2 text-left text-sm hover:bg-slate-100 dark:hover:bg-slate-800" onClick={() => open(r.to)}>{r.label}</button></li>)}
          {!results.length && <li className="p-3 text-sm text-slate-500">No matches</li>}
        </ul>
      </dialog>
    </div>
  )
}

const linkClass = ({ isActive }: { isActive: boolean }) =>
  `flex items-center justify-between rounded-md px-2 py-1.5 text-sm ${isActive ? 'bg-blue-50 font-medium text-blue-800 dark:bg-blue-950 dark:text-cyan-300' : 'hover:bg-slate-100 dark:hover:bg-slate-800'}`
