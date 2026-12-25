-- NexCloud platform features (simulated infrastructure + real governance/security/observability/billing metadata).

-- Compute Engine: Instance Templates & Custom Images
create table instance_templates (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  name varchar(63) not null,
  description varchar(300),
  region varchar(32) not null,
  machine_type varchar(32) not null check (machine_type in ('SMALL','MEDIUM','LARGE')),
  cpu int not null check (cpu > 0),
  memory_mb int not null check (memory_mb > 0),
  operating_system varchar(32) not null,
  created_by uuid references users(id) on delete set null,
  created_at timestamptz not null default now(),
  unique (organization_id, name)
);

create table custom_images (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  name varchar(63) not null,
  os_family varchar(32) not null,
  version varchar(32) not null,
  size_gb int not null check (size_gb > 0),
  status varchar(16) not null default 'READY' check (status in ('READY','DEPRECATED')),
  description varchar(300),
  created_at timestamptz not null default now(),
  unique (organization_id, name)
);

-- Kubernetes (simulated control plane)
create table k8s_clusters (
  id uuid primary key,
  project_id uuid not null references projects(id) on delete cascade,
  name varchar(63) not null,
  region varchar(32) not null,
  version varchar(16) not null,
  node_count int not null check (node_count between 1 and 50),
  node_type varchar(32) not null check (node_type in ('SMALL','MEDIUM','LARGE')),
  status varchar(16) not null default 'RUNNING' check (status in ('RUNNING','DEGRADED','STOPPED')),
  endpoint varchar(128) not null,
  created_at timestamptz not null default now(),
  unique (project_id, name)
);

create table k8s_workloads (
  id uuid primary key,
  cluster_id uuid not null references k8s_clusters(id) on delete cascade,
  namespace varchar(63) not null default 'default',
  name varchar(63) not null,
  kind varchar(32) not null check (kind in ('Deployment','StatefulSet','DaemonSet','Job')),
  image varchar(200) not null,
  replicas int not null check (replicas between 0 and 100),
  status varchar(16) not null default 'HEALTHY' check (status in ('HEALTHY','SCALING','PAUSED')),
  created_at timestamptz not null default now(),
  unique (cluster_id, namespace, name)
);

-- Storage (simulated buckets & objects)
create table storage_buckets (
  id uuid primary key,
  project_id uuid not null references projects(id) on delete cascade,
  name varchar(63) not null unique,
  region varchar(32) not null,
  storage_class varchar(24) not null default 'STANDARD' check (storage_class in ('STANDARD','NEARLINE','COLDLINE')),
  versioning boolean not null default false,
  public_access boolean not null default false,
  created_at timestamptz not null default now()
);

create table storage_objects (
  id uuid primary key,
  bucket_id uuid not null references storage_buckets(id) on delete cascade,
  object_key varchar(255) not null,
  content_type varchar(100) not null default 'text/plain',
  size_bytes bigint not null check (size_bytes >= 0),
  content_preview text,
  etag varchar(64) not null,
  created_at timestamptz not null default now(),
  unique (bucket_id, object_key)
);

-- Networking (simulated VPC, subnets, firewall rules, load balancers)
create table virtual_networks (
  id uuid primary key,
  project_id uuid not null references projects(id) on delete cascade,
  name varchar(63) not null,
  cidr varchar(32) not null,
  region varchar(32) not null,
  routing_mode varchar(16) not null default 'REGIONAL' check (routing_mode in ('REGIONAL','GLOBAL')),
  created_at timestamptz not null default now(),
  unique (project_id, name)
);

create table subnets (
  id uuid primary key,
  network_id uuid not null references virtual_networks(id) on delete cascade,
  name varchar(63) not null,
  cidr varchar(32) not null,
  region varchar(32) not null,
  private_access boolean not null default true,
  created_at timestamptz not null default now(),
  unique (network_id, name)
);

create table firewall_rules (
  id uuid primary key,
  network_id uuid not null references virtual_networks(id) on delete cascade,
  name varchar(63) not null,
  direction varchar(16) not null check (direction in ('INGRESS','EGRESS')),
  action varchar(16) not null check (action in ('ALLOW','DENY')),
  protocol varchar(16) not null check (protocol in ('TCP','UDP','ICMP','ALL')),
  port_range varchar(32) not null default '*',
  source_cidr varchar(32) not null default '0.0.0.0/0',
  priority int not null default 1000 check (priority between 0 and 65535),
  enabled boolean not null default true,
  created_at timestamptz not null default now(),
  unique (network_id, name)
);

create table load_balancers (
  id uuid primary key,
  project_id uuid not null references projects(id) on delete cascade,
  network_id uuid references virtual_networks(id) on delete set null,
  name varchar(63) not null,
  protocol varchar(16) not null check (protocol in ('HTTP','HTTPS','TCP')),
  port int not null check (port between 1 and 65535),
  target_pool varchar(100) not null,
  ip_address varchar(64) not null,
  status varchar(16) not null default 'ACTIVE' check (status in ('ACTIVE','DRAINING')),
  created_at timestamptz not null default now(),
  unique (project_id, name)
);

-- Databases (simulated managed DB instances)
create table database_instances (
  id uuid primary key,
  project_id uuid not null references projects(id) on delete cascade,
  name varchar(63) not null,
  engine varchar(32) not null check (engine in ('PostgreSQL 16','MySQL 8.4','Redis 7')),
  tier varchar(32) not null check (tier in ('db-small','db-medium','db-large')),
  region varchar(32) not null,
  storage_gb int not null check (storage_gb between 10 and 10000),
  status varchar(16) not null default 'RUNNING' check (status in ('RUNNING','STOPPED')),
  endpoint varchar(128) not null,
  created_at timestamptz not null default now(),
  unique (project_id, name)
);

-- IAM: Service Accounts
create table service_accounts (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  project_id uuid references projects(id) on delete set null,
  name varchar(63) not null,
  email varchar(160) not null unique,
  description varchar(300),
  role_id uuid references roles(id) on delete set null,
  disabled boolean not null default false,
  created_at timestamptz not null default now(),
  unique (organization_id, name)
);

-- Security: MFA (TOTP + backup codes), API Keys, Security Policies
create table user_mfa (
  user_id uuid primary key references users(id) on delete cascade,
  secret_base32 varchar(64) not null,
  enabled boolean not null default false,
  enabled_at timestamptz,
  updated_at timestamptz not null default now()
);

create table mfa_backup_codes (
  id uuid primary key,
  user_id uuid not null references users(id) on delete cascade,
  code_hash char(64) not null,
  used_at timestamptz,
  created_at timestamptz not null default now()
);
create index ix_backup_codes_user on mfa_backup_codes (user_id);

create table api_keys (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  user_id uuid not null references users(id) on delete cascade,
  name varchar(80) not null,
  key_prefix varchar(16) not null,
  key_hash char(64) not null unique,
  scope varchar(64) not null default 'read-only',
  expires_at timestamptz,
  last_used_at timestamptz,
  revoked_at timestamptz,
  created_at timestamptz not null default now()
);
create index ix_api_keys_org on api_keys (organization_id);

create table security_policies (
  organization_id uuid primary key references organizations(id) on delete cascade,
  enforce_mfa boolean not null default false,
  require_verified_email boolean not null default true,
  min_password_length int not null default 12 check (min_password_length between 12 and 64),
  session_timeout_hours int not null default 168 check (session_timeout_hours between 1 and 720),
  audit_retention_days int not null default 90 check (audit_retention_days between 7 and 3650),
  allowed_ip_cidrs varchar(500) not null default '0.0.0.0/0',
  updated_at timestamptz not null default now()
);

-- Monitoring: Alert Rules
create table alert_rules (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  project_id uuid references projects(id) on delete set null,
  name varchar(100) not null,
  metric varchar(48) not null,
  operator varchar(8) not null check (operator in ('>','>=','<','<=','==')),
  threshold numeric(12,2) not null,
  severity varchar(16) not null check (severity in ('INFO','WARNING','CRITICAL')),
  enabled boolean not null default true,
  created_at timestamptz not null default now()
);

-- Billing: Budgets & Simulated Invoices
create table billing_budgets (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  project_id uuid references projects(id) on delete set null,
  name varchar(100) not null,
  monthly_limit_usd numeric(12,2) not null check (monthly_limit_usd > 0),
  alert_threshold_pct int not null default 80 check (alert_threshold_pct between 1 and 100),
  created_at timestamptz not null default now()
);

create table billing_invoices (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  invoice_number varchar(40) not null unique,
  period_label varchar(32) not null,
  amount_usd numeric(12,2) not null,
  status varchar(16) not null check (status in ('ESTIMATED','ISSUED','PAID')),
  line_items_json text not null,
  created_at timestamptz not null default now()
);

-- Additional granular permissions for new domains
insert into permissions (code) values
 ('k8s.read'),('k8s.manage'),
 ('network.read'),('network.manage'),
 ('database.read'),('database.manage'),
 ('monitoring.read'),('monitoring.manage'),
 ('security.read'),('security.manage')
on conflict do nothing;

insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Organization Owner'
   and p.code in ('k8s.read','k8s.manage','network.read','network.manage','database.read','database.manage',
                  'monitoring.read','monitoring.manage','security.read','security.manage')
on conflict do nothing;

insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Organization Admin'
   and p.code in ('k8s.read','k8s.manage','network.read','network.manage','database.read','database.manage',
                  'monitoring.read','monitoring.manage','security.read','security.manage')
on conflict do nothing;

insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Project Owner'
   and p.code in ('k8s.read','k8s.manage','network.read','network.manage','database.read','database.manage',
                  'monitoring.read','monitoring.manage')
on conflict do nothing;

insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Project Editor'
   and p.code in ('k8s.read','k8s.manage','network.read','database.read','monitoring.read')
on conflict do nothing;

insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Project Viewer'
   and p.code in ('k8s.read','network.read','database.read','monitoring.read')
on conflict do nothing;

insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Security Admin'
   and p.code in ('security.read','security.manage','network.read','monitoring.read')
on conflict do nothing;

insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Auditor'
   and p.code in ('k8s.read','network.read','database.read','monitoring.read','security.read')
on conflict do nothing;
