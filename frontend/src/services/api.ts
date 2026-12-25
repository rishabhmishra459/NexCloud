import axios, { AxiosError, type InternalAxiosRequestConfig } from 'axios'

// Tokens live only in HttpOnly cookies. Axios copies the XSRF-TOKEN cookie into X-XSRF-TOKEN.
export const api = axios.create({ baseURL: '/api/v1' })

let refreshing: Promise<unknown> | null = null

function refresh() {
  const run = () => api.post('/auth/refresh')
  // The lock serializes refreshes across tabs, so rotation is not mistaken for token theft.
  return (refreshing ??= (navigator.locks ? navigator.locks.request('nc-refresh', run) : run())
    .finally(() => { refreshing = null }))
}

api.interceptors.response.use(undefined, async (error: AxiosError) => {
  const config = error.config as (InternalAxiosRequestConfig & { retried?: boolean }) | undefined
  if (error.response?.status === 401 && config && !config.retried && !config.url?.startsWith('/auth/')) {
    config.retried = true
    await refresh()
    return api(config)
  }
  return Promise.reject(error)
})

export const errorText = (e: unknown) =>
  (e as AxiosError<{ detail?: string }>)?.response?.data?.detail ?? 'Something went wrong. Please try again.'

export type Org = { id: string; name: string }
export type Project = { id: string; slug: string; name: string; description?: string; status: string }
export type Me = { id: string; email: string; displayName: string }
export type Instance = {
  id: string; name: string; region: string; machineType: string; cpu: number; memoryMb: number
  operatingSystem: string; status: string; provider: string; createdAt: string
}
export const get = <T,>(url: string) => api.get<T>(url).then(r => r.data)
