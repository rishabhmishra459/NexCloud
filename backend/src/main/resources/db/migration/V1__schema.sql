-- NexCloud core schema. UUID keys, timestamptz everywhere.
create table users (
  id uuid primary key,
  email varchar(254) not null,
  password_hash varchar(100) not null,
  display_name varchar(100) not null,
  email_verified boolean not null default false,
  version bigint not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create unique index ux_users_email on users (lower(email));

create table user_sessions (
  id uuid primary key,
  user_id uuid not null references users(id) on delete cascade,
  user_agent varchar(300),
  ip_address varchar(64),
  created_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  expires_at timestamptz not null,
  revoked_at timestamptz
);
create index ix_sessions_user on user_sessions (user_id);

create table refresh_tokens (
  id uuid primary key,
  session_id uuid not null references user_sessions(id) on delete cascade,
  token_hash char(64) not null unique,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  used_at timestamptz
);
create index ix_refresh_session on refresh_tokens (session_id);

create table email_verification_tokens (
  id uuid primary key,
  user_id uuid not null references users(id) on delete cascade,
  token_hash char(64) not null unique,
  expires_at timestamptz not null,
  used_at timestamptz,
  created_at timestamptz not null default now()
);

create table password_reset_tokens (
  id uuid primary key,
  user_id uuid not null references users(id) on delete cascade,
  token_hash char(64) not null unique,
  expires_at timestamptz not null,
  used_at timestamptz,
  created_at timestamptz not null default now()
);

create table organizations (
  id uuid primary key,
  name varchar(100) not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table organization_members (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  user_id uuid not null references users(id) on delete cascade,
  created_at timestamptz not null default now(),
  unique (organization_id, user_id)
);

create table projects (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  slug varchar(40) not null unique,
  name varchar(100) not null,
  description varchar(500),
  status varchar(16) not null check (status in ('ACTIVE','ARCHIVED','DELETED')),
  version bigint not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (id, organization_id)
);
create index ix_projects_org on projects (organization_id);

create table roles (
  id uuid primary key,
  organization_id uuid references organizations(id) on delete cascade, -- null = built-in
  name varchar(80) not null,
  created_at timestamptz not null default now()
);
create unique index ux_roles_name on roles (coalesce(organization_id, '00000000-0000-0000-0000-000000000000'::uuid), name);

create table permissions (
  code varchar(64) primary key
);

create table role_permissions (
  role_id uuid not null references roles(id) on delete cascade,
  permission_code varchar(64) not null references permissions(code),
  primary key (role_id, permission_code)
);

-- project_id null = organization-wide assignment (inherited by every project).
create table role_assignments (
  id uuid primary key,
  user_id uuid not null,
  role_id uuid not null references roles(id),
  organization_id uuid not null,
  project_id uuid,
  created_at timestamptz not null default now(),
  foreign key (organization_id, user_id) references organization_members (organization_id, user_id) on delete cascade,
  foreign key (project_id, organization_id) references projects (id, organization_id) on delete cascade
);
create unique index ux_assignment on role_assignments
  (user_id, role_id, organization_id, coalesce(project_id, '00000000-0000-0000-0000-000000000000'::uuid));
create index ix_assignment_lookup on role_assignments (user_id, organization_id);

create table invitations (
  id uuid primary key,
  organization_id uuid not null references organizations(id) on delete cascade,
  project_id uuid references projects(id) on delete cascade,
  email varchar(254) not null,
  role_id uuid not null references roles(id),
  token_hash char(64) not null unique,
  invited_by uuid not null references users(id),
  expires_at timestamptz not null,
  used_at timestamptz,
  created_at timestamptz not null default now()
);

create table compute_instances (
  id uuid primary key,
  project_id uuid not null references projects(id) on delete cascade,
  name varchar(63) not null,
  region varchar(32) not null,
  machine_type varchar(32) not null,
  cpu int not null check (cpu > 0),
  memory_mb int not null check (memory_mb > 0),
  operating_system varchar(32) not null,
  status varchar(16) not null,
  provider varchar(16) not null,
  version bigint not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create unique index ux_instance_name on compute_instances (project_id, name) where status <> 'DELETED';

create table async_jobs (
  id uuid primary key,
  instance_id uuid not null references compute_instances(id) on delete cascade,
  target_status varchar(16) not null,
  status varchar(16) not null check (status in ('PENDING','DONE','FAILED')),
  run_after timestamptz not null,
  created_at timestamptz not null default now()
);
create index ix_jobs_pending on async_jobs (run_after) where status = 'PENDING';

-- No foreign keys on purpose: audit rows must outlive the things they describe.
create table audit_logs (
  id uuid primary key,
  actor_id uuid,
  organization_id uuid,
  project_id uuid,
  action varchar(64) not null,
  resource_type varchar(32),
  resource_id uuid,
  result varchar(16) not null,
  correlation_id varchar(64),
  ip_address varchar(64),
  created_at timestamptz not null default now()
);
create index ix_audit_org on audit_logs (organization_id, created_at desc);
create index ix_audit_actor on audit_logs (actor_id, created_at desc);

create function audit_logs_append_only() returns trigger language plpgsql as $$
begin
  raise exception 'audit_logs is append-only';
end $$;
create trigger trg_audit_append_only before update or delete or truncate on audit_logs
  for each statement execute function audit_logs_append_only();
