type Link = { label: string; to: string; soon?: boolean }
type Item = { label: string; to?: string; children?: Link[] }

export const navigation: Item[] = [
  { label: 'Dashboard', to: '/' },
  { label: 'Getting Started', to: '/getting-started' },
  { label: 'Projects', to: '/projects' },
  {
    label: 'Compute Engine',
    children: [
      { label: 'Virtual Machines', to: '/compute' },
      { label: 'Instance Templates', to: '/instance-templates' },
      { label: 'Images', to: '/images' },
    ],
  },
  {
    label: 'Kubernetes',
    children: [
      { label: 'Clusters', to: '/clusters' },
      { label: 'Workloads', to: '/workloads' },
    ],
  },
  {
    label: 'Storage',
    children: [
      { label: 'Buckets', to: '/buckets' },
      { label: 'Objects', to: '/objects' },
    ],
  },
  {
    label: 'Networking',
    children: [
      { label: 'Virtual Networks', to: '/networks' },
      { label: 'Subnets', to: '/subnets' },
      { label: 'Firewall Rules', to: '/firewall-rules' },
      { label: 'Load Balancers', to: '/load-balancers' },
    ],
  },
  {
    label: 'Databases',
    children: [
      { label: 'Database Instances', to: '/databases' },
    ],
  },
  {
    label: 'IAM',
    children: [
      { label: 'Users', to: '/iam/users' },
      { label: 'Roles', to: '/iam/roles' },
      { label: 'Permissions', to: '/iam/permissions' },
      { label: 'Service Accounts', to: '/iam/service-accounts' },
    ],
  },
  {
    label: 'Security',
    children: [
      { label: 'Security Overview', to: '/security' },
      { label: 'Sessions', to: '/security/sessions' },
      { label: 'MFA', to: '/security/mfa' },
      { label: 'API Keys', to: '/security/api-keys' },
      { label: 'Security Policies', to: '/security/policies' },
    ],
  },
  {
    label: 'Monitoring',
    children: [
      { label: 'Metrics', to: '/metrics' },
      { label: 'Alerts', to: '/alerts' },
      { label: 'Logs', to: '/logs' },
    ],
  },
  {
    label: 'Billing',
    children: [
      { label: 'Overview', to: '/billing' },
      { label: 'Usage', to: '/billing/usage' },
      { label: 'Budgets', to: '/billing/budgets' },
      { label: 'Invoices', to: '/billing/invoices' },
    ],
  },
  { label: 'Audit Logs', to: '/audit-logs' },
  { label: 'Settings', to: '/settings' },
  { label: 'Help and Support', to: '/help' },
]

export const allLinks: Link[] = navigation.flatMap(i => [
  ...(i.to ? [{ label: i.label, to: i.to }] : []),
  ...(i.children ?? []),
])
