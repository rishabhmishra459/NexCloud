insert into permissions (code) values
 ('org.read'),('org.update'),
 ('project.create'),('project.read'),('project.update'),('project.delete'),
 ('compute.instance.create'),('compute.instance.read'),('compute.instance.update'),('compute.instance.delete'),
 ('storage.bucket.create'),('storage.bucket.read'),('storage.object.read'),('storage.object.write'),
 ('iam.user.read'),('iam.user.invite'),('iam.role.read'),('iam.role.create'),('iam.role.assign'),
 ('billing.read'),('billing.manage'),('audit.read');

insert into roles (id, organization_id, name) values
 ('10000000-0000-0000-0000-000000000001', null, 'Organization Owner'),
 ('10000000-0000-0000-0000-000000000002', null, 'Organization Admin'),
 ('10000000-0000-0000-0000-000000000003', null, 'Project Owner'),
 ('10000000-0000-0000-0000-000000000004', null, 'Project Editor'),
 ('10000000-0000-0000-0000-000000000005', null, 'Project Viewer'),
 ('10000000-0000-0000-0000-000000000006', null, 'Security Admin'),
 ('10000000-0000-0000-0000-000000000007', null, 'Billing Admin'),
 ('10000000-0000-0000-0000-000000000008', null, 'Compute Admin'),
 ('10000000-0000-0000-0000-000000000009', null, 'Storage Admin'),
 ('10000000-0000-0000-0000-000000000010', null, 'Auditor');

insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Organization Owner';
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Organization Admin' and p.code <> 'billing.manage';
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Project Owner' and (p.code like 'compute.%' or p.code like 'storage.%'
   or p.code in ('project.read','project.update','project.delete','iam.user.read','iam.role.read','iam.role.assign','audit.read'));
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Project Editor' and (p.code like 'compute.%' or p.code like 'storage.%' or p.code = 'project.read');
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Project Viewer' and p.code in ('project.read','compute.instance.read','storage.bucket.read','storage.object.read');
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Security Admin' and p.code in ('org.read','project.read','iam.user.read','iam.role.read','audit.read');
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Billing Admin' and p.code in ('org.read','project.read','billing.read','billing.manage');
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Compute Admin' and (p.code like 'compute.%' or p.code = 'project.read');
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Storage Admin' and (p.code like 'storage.%' or p.code = 'project.read');
insert into role_permissions select r.id, p.code from roles r, permissions p
 where r.name = 'Auditor' and p.code in ('org.read','project.read','compute.instance.read','storage.bucket.read','iam.user.read','iam.role.read','audit.read');
