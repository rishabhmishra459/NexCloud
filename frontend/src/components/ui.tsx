import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react'
import { errorText } from '../services/api'

export function Logo() {
  return (
    <span className="flex items-center gap-2 font-semibold tracking-tight">
      <svg width="28" height="28" viewBox="0 0 32 32" aria-hidden="true">
        <rect width="32" height="32" rx="8" fill="#1d4ed8" />
        <path d="M9 23V9l14 14V9" fill="none" stroke="#67e8f9" strokeWidth="3.5" strokeLinecap="round" strokeLinejoin="round" />
      </svg>
      NexCloud
    </span>
  )
}

const ToastContext = createContext<(text: string) => void>(() => {})
export const useToast = () => useContext(ToastContext)

export function Toasts({ children }: { children: ReactNode }) {
  const [text, setText] = useState('')
  useEffect(() => {
    if (!text) return
    const t = setTimeout(() => setText(''), 4000)
    return () => clearTimeout(t)
  }, [text])
  return (
    <ToastContext.Provider value={setText}>
      {children}
      <div role="status" className="fixed right-4 bottom-4 z-50 max-w-sm">
        {text && <div className="rounded-lg bg-slate-900 px-4 py-3 text-sm text-white shadow-lg dark:bg-white dark:text-slate-900">{text}</div>}
      </div>
    </ToastContext.Provider>
  )
}

export function Confirm({ label, message, onConfirm, disabled }: { label: string; message: string; onConfirm: () => void; disabled?: boolean }) {
  const ref = useRef<HTMLDialogElement>(null)
  return (
    <>
      <button className="btn-ghost" disabled={disabled} onClick={() => ref.current?.showModal()}>{label}</button>
      <dialog ref={ref} className="card m-auto w-[min(90vw,24rem)] text-inherit backdrop:bg-black/40">
        <p className="mb-4 text-sm">{message}</p>
        <div className="flex justify-end gap-2">
          <button className="btn-ghost" onClick={() => ref.current?.close()}>Cancel</button>
          <button className="btn" onClick={() => { ref.current?.close(); onConfirm() }}>{label}</button>
        </div>
      </dialog>
    </>
  )
}

export const Skeleton = () => (
  <div className="space-y-3" aria-label="Loading">
    {[0, 1, 2].map(i => <div key={i} className="h-10 animate-pulse rounded-lg bg-slate-200 dark:bg-slate-800" />)}
  </div>
)
export const Empty = ({ children }: { children: ReactNode }) => <div className="card text-center text-sm text-slate-500">{children}</div>
export const ErrorState = ({ error }: { error: unknown }) => <div role="alert" className="card border-red-300 text-sm text-red-700 dark:text-red-400">{errorText(error)}</div>
export const Title = ({ children, action }: { children: ReactNode; action?: ReactNode }) => (
  <div className="mb-5 flex flex-wrap items-center justify-between gap-3"><h1 className="text-xl font-semibold">{children}</h1>{action}</div>
)

type Column<T> = { header: string; value: (row: T) => string; render?: (row: T) => ReactNode }

export function Table<T>({ rows, columns, rowKey }: { rows: T[]; columns: Column<T>[]; rowKey: (row: T) => string }) {
  const [query, setQuery] = useState('')
  const [sort, setSort] = useState({ col: 0, dir: 1 })
  const [page, setPage] = useState(0)
  const q = query.toLowerCase()
  const found = rows
    .filter(r => columns.some(c => c.value(r).toLowerCase().includes(q)))
    .sort((a, b) => sort.dir * columns[sort.col].value(a).localeCompare(columns[sort.col].value(b), undefined, { numeric: true }))
  const pages = Math.max(1, Math.ceil(found.length / 10))
  const current = Math.min(page, pages - 1)
  return (
    <div className="card p-0">
      <div className="p-3">
        <input className="input max-w-xs" placeholder="Filter…" aria-label="Filter table" value={query} onChange={e => { setQuery(e.target.value); setPage(0) }} />
      </div>
      <div className="overflow-x-auto">
        <table className="w-full text-left text-sm">
          <thead className="text-slate-500">
            <tr>{columns.map((c, i) => (
              <th key={c.header} className="px-4 py-2 font-medium" aria-sort={sort.col === i ? (sort.dir === 1 ? 'ascending' : 'descending') : 'none'}>
                <button className="cursor-pointer" onClick={() => setSort({ col: i, dir: sort.col === i ? -sort.dir : 1 })}>{c.header}{sort.col === i ? (sort.dir === 1 ? ' ↑' : ' ↓') : ''}</button>
              </th>))}</tr>
          </thead>
          <tbody>
            {found.slice(current * 10, current * 10 + 10).map(r => (
              <tr key={rowKey(r)} className="border-t border-slate-200 dark:border-slate-800">
                {columns.map(c => <td key={c.header} className="px-4 py-2.5">{c.render ? c.render(r) : c.value(r)}</td>)}
              </tr>))}
          </tbody>
        </table>
      </div>
      <div className="flex items-center justify-between p-3 text-sm text-slate-500">
        <span>{found.length} item(s)</span>
        <span className="flex items-center gap-2">
          <button className="btn-ghost" disabled={current === 0} onClick={() => setPage(current - 1)}>Previous</button>
          {current + 1} / {pages}
          <button className="btn-ghost" disabled={current >= pages - 1} onClick={() => setPage(current + 1)}>Next</button>
        </span>
      </div>
    </div>
  )
}
