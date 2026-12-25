import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode, useEffect } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter, Link, Route, Routes, useNavigate } from 'react-router-dom'
import { Empty, Title, Toasts, useToast } from './components/ui'
import Layout from './layouts/Layout'
import { AuditLogs, Roles, Sessions, Settings, Users } from './pages/Admin'
import { Forgot, Login, Register, Reset, Verify } from './pages/Auth'
import { Dashboard, ProjectPage, Projects } from './pages/Console'
import { ApiKeys, MfaPage, Permissions, SecurityOverview, SecurityPolicies, ServiceAccounts } from './pages/Governance'
import { Alerts, BillingBudgets, BillingInvoices, BillingOverview, BillingUsage, Logs, Metrics } from './pages/Observability'
import { Buckets, Clusters, ComputeAll, Databases, FirewallRules, Images, InstanceTemplates, LoadBalancers, Objects, Subnets, VirtualNetworks, Workloads } from './pages/Platform'
import { api, errorText } from './services/api'
import './styles.css'

function NotFound() {
  return <Empty>Page not found. <Link className="underline" to="/">Go to the dashboard</Link></Empty>
}

const Info = ({ title, steps }: { title: string; steps: string[] }) => (
  <><Title>{title}</Title><ol className="card list-decimal space-y-2 pl-8 text-sm">{steps.map(s => <li key={s}>{s}</li>)}</ol></>
)

function AcceptInvite() {
  const nav = useNavigate()
  const toast = useToast()
  const token = new URLSearchParams(window.location.hash.slice(1)).get('token')
  const accept = () => api.post('/iam/invitations/accept', { token }).then(() => { toast('Invitation accepted'); nav('/') }, e => toast(errorText(e)))
  return <><Title>Organization invitation</Title><button className="btn" onClick={accept}>Accept invitation</button></>
}

const client = new QueryClient({ defaultOptions: { queries: { retry: 1 } } })

function App() {
  useEffect(() => { api.get('/auth/csrf').catch(() => {}) }, [])
  return (
    <Routes>
      <Route path="/login" element={<Login />} />
      <Route path="/register" element={<Register />} />
      <Route path="/forgot-password" element={<Forgot />} />
      <Route path="/reset-password" element={<Reset />} />
      <Route path="/verify-email" element={<Verify />} />
      <Route element={<Layout />}>
        <Route index element={<Dashboard />} />
        <Route path="projects" element={<Projects />} />
        <Route path="projects/:id" element={<ProjectPage />} />
        <Route path="compute" element={<ComputeAll />} />
        <Route path="instance-templates" element={<InstanceTemplates />} />
        <Route path="images" element={<Images />} />
        <Route path="clusters" element={<Clusters />} />
        <Route path="workloads" element={<Workloads />} />
        <Route path="buckets" element={<Buckets />} />
        <Route path="objects" element={<Objects />} />
        <Route path="networks" element={<VirtualNetworks />} />
        <Route path="subnets" element={<Subnets />} />
        <Route path="firewall-rules" element={<FirewallRules />} />
        <Route path="load-balancers" element={<LoadBalancers />} />
        <Route path="databases" element={<Databases />} />
        <Route path="iam/users" element={<Users />} />
        <Route path="iam/roles" element={<Roles />} />
        <Route path="iam/permissions" element={<Permissions />} />
        <Route path="iam/service-accounts" element={<ServiceAccounts />} />
        <Route path="security" element={<SecurityOverview />} />
        <Route path="security/sessions" element={<Sessions />} />
        <Route path="security/mfa" element={<MfaPage />} />
        <Route path="security/api-keys" element={<ApiKeys />} />
        <Route path="security/policies" element={<SecurityPolicies />} />
        <Route path="metrics" element={<Metrics />} />
        <Route path="alerts" element={<Alerts />} />
        <Route path="logs" element={<Logs />} />
        <Route path="billing" element={<BillingOverview />} />
        <Route path="billing/usage" element={<BillingUsage />} />
        <Route path="billing/budgets" element={<BillingBudgets />} />
        <Route path="billing/invoices" element={<BillingInvoices />} />
        <Route path="audit-logs" element={<AuditLogs />} />
        <Route path="settings" element={<Settings />} />
        <Route path="accept-invite" element={<AcceptInvite />} />
        <Route path="getting-started" element={<Info title="Getting Started" steps={['Create an organization on the dashboard.', 'Create a project.', 'Deploy VMs, Kubernetes clusters, Storage buckets, VPC networks, and Databases.', 'Configure IAM, MFA, API keys, Alerts, and Billing budgets.']} />} />
        <Route path="help" element={<Info title="Help and Support" steps={['See README.md for setup and security notes.', 'Include the correlationId from an error response when reporting a problem.', 'Local emails (verification & invitations) appear in Mailpit at http://localhost:8025.']} />} />
        <Route path="*" element={<NotFound />} />
      </Route>
    </Routes>
  )
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={client}>
      <Toasts><BrowserRouter><App /></BrowserRouter></Toasts>
    </QueryClientProvider>
  </StrictMode>,
)
