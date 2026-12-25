package com.nexcloud.platform;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexcloud.audit.AuditService;
import com.nexcloud.common.ApiException;
import com.nexcloud.iam.AccessService;
import com.nexcloud.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Monitoring (metrics, alerts, logs) and simulated Billing (overview, usage, budgets, invoices). */
@RestController
@RequestMapping("/api/v1")
public class ObservabilityController {
    private static final Map<String, BigDecimal> VM_MONTHLY = Map.of(
            "SMALL", new BigDecimal("18.00"),
            "MEDIUM", new BigDecimal("36.00"),
            "LARGE", new BigDecimal("72.00"));
    private static final Map<String, BigDecimal> DB_MONTHLY = Map.of(
            "db-small", new BigDecimal("29.00"),
            "db-medium", new BigDecimal("68.00"),
            "db-large", new BigDecimal("140.00"));

    private final JdbcClient jdbc;
    private final AccessService access;
    private final AuditService audit;
    private final ObjectMapper mapper;

    public ObservabilityController(JdbcClient jdbc, AccessService access, AuditService audit, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.mapper = mapper;
    }

    // ---- Monitoring: Metrics ----

    @GetMapping("/monitoring/metrics")
    Map<String, Object> metrics(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "monitoring.read");
        var counts = resourceCounts(organizationId);
        var auditActivity = jdbc.sql("""
                        select to_char(date_trunc('hour', created_at), 'HH24:00') as bucket,
                               count(*) filter (where result = 'SUCCESS') as success,
                               count(*) filter (where result <> 'SUCCESS') as failed
                        from audit_logs
                        where organization_id = ? and created_at > now() - interval '24 hours'
                        group by 1 order by 1""")
                .param(organizationId).query().listOfRows();
        var byProject = jdbc.sql("""
                        select p.name as project,
                               (select count(*) from compute_instances i where i.project_id = p.id and i.status <> 'DELETED') as vms,
                               (select coalesce(sum(i.cpu), 0) from compute_instances i where i.project_id = p.id and i.status <> 'DELETED') as cpu,
                               (select count(*) from k8s_clusters c where c.project_id = p.id) as clusters,
                               (select count(*) from database_instances d where d.project_id = p.id) as databases,
                               (select count(*) from storage_buckets b where b.project_id = p.id) as buckets
                        from projects p where p.organization_id = ? and p.status <> 'DELETED'
                        order by p.name""")
                .param(organizationId).query().listOfRows();
        return Map.of("counts", counts, "auditActivity", auditActivity, "byProject", byProject);
    }

    // ---- Monitoring: Alerts ----

    record NewAlert(@NotNull UUID organizationId, UUID projectId,
                    @NotBlank @Size(max = 100) String name,
                    @NotBlank String metric,
                    @NotBlank String operator,
                    @NotNull BigDecimal threshold,
                    @NotBlank String severity) { }
    record PatchAlert(Boolean enabled) { }

    @GetMapping("/monitoring/alerts")
    List<Map<String, Object>> alerts(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "monitoring.read");
        Map<String, Double> live = metricMap(resourceCounts(organizationId));
        var rows = jdbc.sql("""
                        select a.id, a.project_id as "projectId", p.name as "projectName", a.name, a.metric,
                               a.operator, a.threshold, a.severity, a.enabled, a.created_at as "createdAt"
                        from alert_rules a left join projects p on p.id = a.project_id
                        where a.organization_id = ? order by a.created_at desc""")
                .param(organizationId).query().listOfRows();
        List<Map<String, Object>> out = new ArrayList<>();
        for (var r : rows) {
            Map<String, Object> item = new LinkedHashMap<>(r);
            double current = live.getOrDefault(String.valueOf(r.get("metric")), 0.0);
            double threshold = ((BigDecimal) r.get("threshold")).doubleValue();
            boolean firing = Boolean.TRUE.equals(r.get("enabled"))
                    && compare(current, String.valueOf(r.get("operator")), threshold);
            item.put("currentValue", current);
            item.put("state", !Boolean.TRUE.equals(r.get("enabled")) ? "MUTED" : firing ? "FIRING" : "OK");
            out.add(item);
        }
        return out;
    }

    @PostMapping("/monitoring/alerts")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createAlert(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewAlert b) {
        access.require(me.id(), b.organizationId(), null, "monitoring.manage");
        if (!Set.of("vm_count", "running_vms", "total_cpu", "cluster_count", "k8s_nodes", "db_count",
                "bucket_count", "denied_events_24h", "estimated_cost_usd").contains(b.metric())) {
            throw ApiException.badRequest("Unknown metric");
        }
        if (!Set.of(">", ">=", "<", "<=", "==").contains(b.operator())
                || !Set.of("INFO", "WARNING", "CRITICAL").contains(b.severity())) {
            throw ApiException.badRequest("Invalid operator or severity");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into alert_rules (id, organization_id, project_id, name, metric, operator, threshold, severity)
                        values (?,?,?,?,?,?,?,?)""")
                .params(id, b.organizationId(), b.projectId(), b.name().trim(), b.metric(),
                        b.operator(), b.threshold(), b.severity()).update();
        audit.success(me.id(), b.organizationId(), b.projectId(), "monitoring.alert.create", "alert_rule", id);
        return Map.of("id", id);
    }

    @PatchMapping("/monitoring/alerts/{id}")
    @Transactional
    void patchAlert(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                    @RequestParam UUID organizationId, @Valid @RequestBody PatchAlert b) {
        access.require(me.id(), organizationId, null, "monitoring.manage");
        if (b.enabled() != null) {
            if (jdbc.sql("update alert_rules set enabled = ? where id = ? and organization_id = ?")
                    .params(b.enabled(), id, organizationId).update() == 0) throw ApiException.notFound();
        }
        audit.success(me.id(), organizationId, null, "monitoring.alert.update", "alert_rule", id);
    }

    @DeleteMapping("/monitoring/alerts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteAlert(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                     @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "monitoring.manage");
        if (jdbc.sql("delete from alert_rules where id = ? and organization_id = ?")
                .params(id, organizationId).update() == 0) throw ApiException.notFound();
        audit.success(me.id(), organizationId, null, "monitoring.alert.delete", "alert_rule", id);
    }

    // ---- Monitoring: Logs ----

    @GetMapping("/monitoring/logs")
    List<Map<String, Object>> logs(@AuthenticationPrincipal CurrentUser me,
                                   @RequestParam UUID organizationId,
                                   @RequestParam(defaultValue = "") String level,
                                   @RequestParam(defaultValue = "") String q) {
        access.require(me.id(), organizationId, null, "monitoring.read");
        String like = "%" + q.trim().toLowerCase(Locale.ROOT) + "%";
        return jdbc.sql("""
                        select a.id, a.created_at as timestamp,
                               case when a.result = 'SUCCESS' then 'INFO'
                                    when a.result = 'DENIED' then 'WARN'
                                    else 'ERROR' end as level,
                               coalesce(a.resource_type, 'system') as source,
                               a.action as message,
                               coalesce(u.email, 'system') as actor,
                               a.result, a.correlation_id as "correlationId", a.ip_address as "ipAddress"
                        from audit_logs a left join users u on u.id = a.actor_id
                        where a.organization_id = :org
                          and (:level = '' or
                               (:level = 'INFO' and a.result = 'SUCCESS') or
                               (:level = 'WARN' and a.result = 'DENIED') or
                               (:level = 'ERROR' and a.result not in ('SUCCESS','DENIED')))
                          and (:q = '' or lower(a.action) like :like
                               or lower(coalesce(a.resource_type, '')) like :like
                               or lower(coalesce(u.email, '')) like :like)
                        order by a.created_at desc limit 200""")
                .param("org", organizationId).param("level", level.toUpperCase(Locale.ROOT))
                .param("q", q.trim()).param("like", like).query().listOfRows();
    }

    // ---- Billing (simulated estimates from real DB rows) ----

    @GetMapping("/billing/overview")
    Map<String, Object> billingOverview(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "billing.read");
        List<Map<String, Object>> lines = computeUsageLines(organizationId);
        BigDecimal total = lines.stream()
                .map(l -> (BigDecimal) l.get("estimatedMonthlyUsd"))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        Map<String, BigDecimal> byService = new LinkedHashMap<>();
        for (var l : lines) {
            String svc = String.valueOf(l.get("service"));
            byService.merge(svc, (BigDecimal) l.get("estimatedMonthlyUsd"), BigDecimal::add);
        }
        List<Map<String, Object>> breakdown = byService.entrySet().stream()
                .map(e -> Map.<String, Object>of("service", e.getKey(), "amountUsd", e.getValue()))
                .toList();
        return Map.of(
                "period", YearMonth.now().toString(),
                "simulated", true,
                "estimatedMonthlyUsd", total,
                "breakdown", breakdown,
                "lineCount", lines.size());
    }

    @GetMapping("/billing/usage")
    List<Map<String, Object>> billingUsage(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "billing.read");
        return computeUsageLines(organizationId);
    }

    record NewBudget(@NotNull UUID organizationId, UUID projectId,
                     @NotBlank @Size(max = 100) String name,
                     @NotNull @DecimalMin("1.00") BigDecimal monthlyLimitUsd,
                     @Min(1) @Max(100) int alertThresholdPct) { }

    @GetMapping("/billing/budgets")
    List<Map<String, Object>> budgets(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "billing.read");
        BigDecimal spend = computeUsageLines(organizationId).stream()
                .map(l -> (BigDecimal) l.get("estimatedMonthlyUsd"))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        var rows = jdbc.sql("""
                        select b.id, b.project_id as "projectId", p.name as "projectName", b.name,
                               b.monthly_limit_usd as "monthlyLimitUsd",
                               b.alert_threshold_pct as "alertThresholdPct", b.created_at as "createdAt"
                        from billing_budgets b left join projects p on p.id = b.project_id
                        where b.organization_id = ? order by b.created_at desc""")
                .param(organizationId).query().listOfRows();
        List<Map<String, Object>> out = new ArrayList<>();
        for (var r : rows) {
            Map<String, Object> item = new LinkedHashMap<>(r);
            BigDecimal limit = (BigDecimal) r.get("monthlyLimitUsd");
            int pct = limit.signum() > 0
                    ? spend.multiply(new BigDecimal("100")).divide(limit, 0, RoundingMode.HALF_UP).intValue() : 0;
            item.put("currentSpendUsd", spend);
            item.put("percentUsed", pct);
            out.add(item);
        }
        return out;
    }

    @PostMapping("/billing/budgets")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> createBudget(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody NewBudget b) {
        access.require(me.id(), b.organizationId(), null, "billing.manage");
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into billing_budgets (id, organization_id, project_id, name, monthly_limit_usd, alert_threshold_pct)
                        values (?,?,?,?,?,?)""")
                .params(id, b.organizationId(), b.projectId(), b.name().trim(),
                        b.monthlyLimitUsd(), b.alertThresholdPct()).update();
        audit.success(me.id(), b.organizationId(), b.projectId(), "billing.budget.create", "budget", id);
        return Map.of("id", id);
    }

    @DeleteMapping("/billing/budgets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteBudget(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                      @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "billing.manage");
        if (jdbc.sql("delete from billing_budgets where id = ? and organization_id = ?")
                .params(id, organizationId).update() == 0) throw ApiException.notFound();
        audit.success(me.id(), organizationId, null, "billing.budget.delete", "budget", id);
    }

    @GetMapping("/billing/invoices")
    List<Map<String, Object>> invoices(@AuthenticationPrincipal CurrentUser me, @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "billing.read");
        return jdbc.sql("""
                        select id, invoice_number as "invoiceNumber", period_label as "periodLabel",
                               amount_usd as "amountUsd", status, line_items_json as "lineItemsJson",
                               created_at as "createdAt"
                        from billing_invoices where organization_id = ? order by created_at desc""")
                .param(organizationId).query().listOfRows();
    }

    record GenerateInvoice(@NotNull UUID organizationId) { }

    @PostMapping("/billing/invoices/generate")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> generateInvoice(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody GenerateInvoice b) {
        access.require(me.id(), b.organizationId(), null, "billing.manage");
        List<Map<String, Object>> lines = computeUsageLines(b.organizationId());
        BigDecimal total = lines.stream()
                .map(l -> (BigDecimal) l.get("estimatedMonthlyUsd"))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        String json;
        try {
            json = mapper.writeValueAsString(lines);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        UUID id = UUID.randomUUID();
        String number = "SIM-" + YearMonth.now().toString().replace("-", "") + "-"
                + id.toString().substring(0, 6).toUpperCase(Locale.ROOT);
        jdbc.sql("""
                        insert into billing_invoices (id, organization_id, invoice_number, period_label,
                            amount_usd, status, line_items_json)
                        values (?,?,?,?,?,'ESTIMATED',?)""")
                .params(id, b.organizationId(), number, YearMonth.now().toString(), total, json).update();
        audit.success(me.id(), b.organizationId(), null, "billing.invoice.generate", "invoice", id);
        return Map.of("id", id, "invoiceNumber", number, "amountUsd", total);
    }

    @DeleteMapping("/billing/invoices/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteInvoice(@AuthenticationPrincipal CurrentUser me, @PathVariable UUID id,
                       @RequestParam UUID organizationId) {
        access.require(me.id(), organizationId, null, "billing.manage");
        if (jdbc.sql("delete from billing_invoices where id = ? and organization_id = ?")
                .params(id, organizationId).update() == 0) throw ApiException.notFound();
    }

    // ---- Shared calculation helpers ----

    private Map<String, Object> resourceCounts(UUID org) {
        long vms = singleLong("select count(*) from compute_instances i join projects p on p.id = i.project_id "
                + "where p.organization_id = ? and i.status <> 'DELETED'", org);
        long runningVms = singleLong("select count(*) from compute_instances i join projects p on p.id = i.project_id "
                + "where p.organization_id = ? and i.status = 'RUNNING'", org);
        long totalCpu = singleLong("select coalesce(sum(i.cpu), 0) from compute_instances i join projects p on p.id = i.project_id "
                + "where p.organization_id = ? and i.status <> 'DELETED'", org);
        long totalMemMb = singleLong("select coalesce(sum(i.memory_mb), 0) from compute_instances i join projects p on p.id = i.project_id "
                + "where p.organization_id = ? and i.status <> 'DELETED'", org);
        long clusters = singleLong("select count(*) from k8s_clusters c join projects p on p.id = c.project_id "
                + "where p.organization_id = ?", org);
        long k8sNodes = singleLong("select coalesce(sum(c.node_count), 0) from k8s_clusters c join projects p on p.id = c.project_id "
                + "where p.organization_id = ?", org);
        long databases = singleLong("select count(*) from database_instances d join projects p on p.id = d.project_id "
                + "where p.organization_id = ?", org);
        long buckets = singleLong("select count(*) from storage_buckets b join projects p on p.id = b.project_id "
                + "where p.organization_id = ?", org);
        long networks = singleLong("select count(*) from virtual_networks n join projects p on p.id = n.project_id "
                + "where p.organization_id = ?", org);
        long loadBalancers = singleLong("select count(*) from load_balancers l join projects p on p.id = l.project_id "
                + "where p.organization_id = ?", org);
        long denied24h = singleLong("select count(*) from audit_logs where organization_id = ? "
                + "and result = 'DENIED' and created_at > now() - interval '24 hours'", org);
        BigDecimal estCost = computeUsageLines(org).stream()
                .map(l -> (BigDecimal) l.get("estimatedMonthlyUsd"))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("vmCount", vms);
        m.put("runningVms", runningVms);
        m.put("totalCpu", totalCpu);
        m.put("totalMemoryGb", totalMemMb / 1024);
        m.put("clusterCount", clusters);
        m.put("k8sNodes", k8sNodes);
        m.put("dbCount", databases);
        m.put("bucketCount", buckets);
        m.put("networkCount", networks);
        m.put("lbCount", loadBalancers);
        m.put("deniedEvents24h", denied24h);
        m.put("estimatedCostUsd", estCost);
        return m;
    }

    private long singleLong(String sql, UUID org) {
        return jdbc.sql(sql).param(org).query(Long.class).single();
    }

    private Map<String, Double> metricMap(Map<String, Object> c) {
        Map<String, Double> m = new HashMap<>();
        m.put("vm_count", ((Number) c.get("vmCount")).doubleValue());
        m.put("running_vms", ((Number) c.get("runningVms")).doubleValue());
        m.put("total_cpu", ((Number) c.get("totalCpu")).doubleValue());
        m.put("cluster_count", ((Number) c.get("clusterCount")).doubleValue());
        m.put("k8s_nodes", ((Number) c.get("k8sNodes")).doubleValue());
        m.put("db_count", ((Number) c.get("dbCount")).doubleValue());
        m.put("bucket_count", ((Number) c.get("bucketCount")).doubleValue());
        m.put("denied_events_24h", ((Number) c.get("deniedEvents24h")).doubleValue());
        m.put("estimated_cost_usd", ((Number) c.get("estimatedCostUsd")).doubleValue());
        return m;
    }

    private boolean compare(double current, String op, double target) {
        return switch (op) {
            case ">" -> current > target;
            case ">=" -> current >= target;
            case "<" -> current < target;
            case "<=" -> current <= target;
            case "==" -> Math.abs(current - target) < 0.0001;
            default -> false;
        };
    }

    private List<Map<String, Object>> computeUsageLines(UUID org) {
        List<Map<String, Object>> lines = new ArrayList<>();
        jdbc.sql("""
                        select p.name as project, i.name, i.machine_type as spec, i.status
                        from compute_instances i join projects p on p.id = i.project_id
                        where p.organization_id = ? and i.status <> 'DELETED'""")
                .param(org).query().listOfRows().forEach(r -> {
                    BigDecimal rate = VM_MONTHLY.getOrDefault(String.valueOf(r.get("spec")), new BigDecimal("18.00"));
                    if ("STOPPED".equals(r.get("status"))) rate = rate.multiply(new BigDecimal("0.20"));
                    lines.add(line("Compute Engine", String.valueOf(r.get("project")), String.valueOf(r.get("name")),
                            r.get("spec") + " (" + r.get("status") + ")", "1 VM-mo", rate));
                });
        jdbc.sql("""
                        select p.name as project, c.name, c.node_type as spec, c.node_count as nodes, c.status
                        from k8s_clusters c join projects p on p.id = c.project_id
                        where p.organization_id = ?""")
                .param(org).query().listOfRows().forEach(r -> {
                    int nodes = ((Number) r.get("nodes")).intValue();
                    BigDecimal perNode = VM_MONTHLY.getOrDefault(String.valueOf(r.get("spec")), new BigDecimal("18.00"));
                    BigDecimal cost = perNode.multiply(BigDecimal.valueOf(nodes)).add(new BigDecimal("35.00"));
                    if ("STOPPED".equals(r.get("status"))) cost = new BigDecimal("35.00");
                    lines.add(line("Kubernetes", String.valueOf(r.get("project")), String.valueOf(r.get("name")),
                            nodes + "x " + r.get("spec"), nodes + " node-mo", cost));
                });
        jdbc.sql("""
                        select p.name as project, d.name, d.engine, d.tier, d.storage_gb as storage, d.status
                        from database_instances d join projects p on p.id = d.project_id
                        where p.organization_id = ?""")
                .param(org).query().listOfRows().forEach(r -> {
                    int gb = ((Number) r.get("storage")).intValue();
                    BigDecimal base = DB_MONTHLY.getOrDefault(String.valueOf(r.get("tier")), new BigDecimal("29.00"));
                    BigDecimal storageCost = new BigDecimal("0.12").multiply(BigDecimal.valueOf(gb));
                    BigDecimal cost = ("STOPPED".equals(r.get("status")) ? BigDecimal.ZERO : base).add(storageCost);
                    lines.add(line("Databases", String.valueOf(r.get("project")), String.valueOf(r.get("name")),
                            r.get("engine") + " " + r.get("tier"), gb + " GB", cost));
                });
        jdbc.sql("""
                        select p.name as project, l.name, l.protocol, l.port
                        from load_balancers l join projects p on p.id = l.project_id
                        where p.organization_id = ?""")
                .param(org).query().listOfRows().forEach(r -> lines.add(line(
                        "Networking", String.valueOf(r.get("project")), String.valueOf(r.get("name")),
                        r.get("protocol") + ":" + r.get("port"), "1 LB-mo", new BigDecimal("18.00"))));
        jdbc.sql("""
                        select p.name as project, b.name, b.storage_class as cls,
                               coalesce((select sum(o.size_bytes) from storage_objects o where o.bucket_id = b.id), 0) as bytes
                        from storage_buckets b join projects p on p.id = b.project_id
                        where p.organization_id = ?""")
                .param(org).query().listOfRows().forEach(r -> {
                    long bytes = ((Number) r.get("bytes")).longValue();
                    BigDecimal cost = new BigDecimal("1.00")
                            .add(BigDecimal.valueOf(bytes).divide(new BigDecimal("1073741824"), 4, RoundingMode.HALF_UP)
                                    .multiply(new BigDecimal("0.023")));
                    lines.add(line("Storage", String.valueOf(r.get("project")), String.valueOf(r.get("name")),
                            String.valueOf(r.get("cls")), bytes + " B", cost));
                });
        return lines;
    }

    private Map<String, Object> line(String service, String project, String resource, String detail,
                                     String quantity, BigDecimal amount) {
        return Map.of(
                "service", service,
                "project", project,
                "resource", resource,
                "detail", detail,
                "quantity", quantity,
                "estimatedMonthlyUsd", amount.setScale(2, RoundingMode.HALF_UP));
    }
}
