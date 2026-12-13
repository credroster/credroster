package dev.credroster.audit;

import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import io.micronaut.transaction.TransactionOperations;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Reads an organization's audit log a page at a time, with optional filters, by keyset on {@code (created_at, id)}: a
 * page continues strictly after (or before) the cursor, so entries written meanwhile are never skipped or repeated and
 * deep pages cost the same as the first. Every value is bound as a parameter.
 */
@Singleton
public class AuditReader {

    /** A page of entries and where the next one starts; {@code next} is null at the end. */
    public record Page(List<AuditEntry> entries, @Nullable AuditCursor next) {
    }

    private final TransactionOperations<Connection> tx;

    public AuditReader(TransactionOperations<Connection> tx) {
        this.tx = tx;
    }

    /** Runs a query on the current transaction's connection, or in a read-only one of its own. */
    private <T> T withConnection(SqlWork<T> work) {
        return tx.executeRead(status -> {
            try {
                return work.run(status.getConnection());
            } catch (SQLException e) {
                throw new IllegalStateException("could not read the audit log", e);
            }
        });
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    /**
     * @param ascending oldest first (exports, streams) or newest first (the Audit page)
     */
    public Page page(UUID organizationId, AuditQuery query, @Nullable AuditCursor after, int limit,
                     boolean ascending) {
        StringBuilder sql = new StringBuilder("SELECT * FROM audit_log WHERE organization_id = ?");
        List<Object> params = new ArrayList<>(List.of(organizationId));
        if (query.from() != null) {
            sql.append(" AND created_at >= ?");
            params.add(Timestamp.from(query.from()));
        }
        if (query.to() != null) {
            sql.append(" AND created_at < ?");
            params.add(Timestamp.from(query.to()));
        }
        List<String> actions = actionsFor(query);
        if (actions != null) {
            sql.append(" AND action = ANY (?)");
            params.add(actions);
        }
        if (query.actorId() != null) {
            sql.append(" AND actor_id = ?");
            params.add(query.actorId());
        }
        if (query.subjectId() != null) {
            sql.append(" AND subject_id = ?");
            params.add(query.subjectId());
        }
        if (query.person() != null) {
            sql.append(" AND (actor_id = ? OR subject_id = ?)");
            params.add(query.person());
            params.add(query.person());
        }
        if (query.targetType() != null) {
            sql.append(" AND target_type = ?");
            params.add(query.targetType());
        }
        if (query.targetId() != null) {
            sql.append(" AND target_id = ?");
            params.add(query.targetId());
        }
        if (after != null) {
            sql.append(ascending ? " AND (created_at, id) > (?, ?)" : " AND (created_at, id) < (?, ?)");
            params.add(Timestamp.from(after.createdAt()));
            params.add(after.id());
        }
        sql.append(ascending ? " ORDER BY created_at, id" : " ORDER BY created_at DESC, id DESC");
        sql.append(" LIMIT ?");
        params.add(limit);

        List<AuditEntry> scanned = query(sql.toString(), params);
        AuditCursor next = scanned.size() < limit ? null : AuditCursor.of(scanned.getLast());
        // Severity can depend on an entry's data, so the actions above include every action that might qualify;
        // drop the ones that do not. A page may then hold fewer than the limit; the cursor still moves past them.
        List<AuditEntry> kept = query.minSeverity() == null ? scanned : scanned.stream()
                .filter(e -> severity(e).atLeast(query.minSeverity())).toList();
        return new Page(kept, next);
    }

    /** How many entries match, for a confirmation ("the next purge deletes 1,204 entries"). */
    public long countBefore(UUID organizationId, java.time.Instant before) {
        return withConnection(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT count(*) FROM audit_log WHERE organization_id = ? AND created_at < ?")) {
                ps.setObject(1, organizationId);
                ps.setTimestamp(2, Timestamp.from(before));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    /**
     * How many of an organization's entries come after a cursor: a stream's backlog. With {@code actions}, only
     * those actions count (a stream's own filter; its minimum severity is not applied, so this is an upper bound).
     */
    public long countAfter(UUID organizationId, java.time.Instant at, @Nullable UUID id, List<String> actions) {
        return withConnection(c -> {
            String sql = (id == null
                    ? "SELECT count(*) FROM audit_log WHERE organization_id = ? AND created_at >= ?"
                    : "SELECT count(*) FROM audit_log WHERE organization_id = ? AND (created_at, id) > (?, ?)")
                    + (actions.isEmpty() ? "" : " AND action = ANY (?)");
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                int i = 1;
                ps.setObject(i++, organizationId);
                ps.setTimestamp(i++, Timestamp.from(at));
                if (id != null) {
                    ps.setObject(i++, id);
                }
                if (!actions.isEmpty()) {
                    ps.setArray(i, c.createArrayOf("text", actions.toArray()));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    /** The severity of an entry, from its action and data. */
    static AuditSeverity severity(AuditEntry entry) {
        try {
            return AuditAction.valueOf(entry.action()).severity(AuditData.parse(entry.data()));
        } catch (IllegalArgumentException unknown) {
            return AuditSeverity.INFO;
        }
    }

    /** The action names to match, or null for all. */
    private static @Nullable List<String> actionsFor(AuditQuery query) {
        List<AuditAction> chosen = query.actions().isEmpty() ? null : List.copyOf(query.actions());
        if (query.minSeverity() != null) {
            List<AuditAction> base = chosen == null ? Arrays.asList(AuditAction.values()) : chosen;
            chosen = base.stream().filter(a -> mayReach(a, query.minSeverity())).toList();
        }
        return chosen == null ? null : chosen.stream().map(Enum::name).toList();
    }

    /** Whether any entry of this action can reach the severity: the most severe it can be. */
    private static boolean mayReach(AuditAction action, AuditSeverity min) {
        return action.severity(java.util.Map.of()).atLeast(min) || action.dependsOnData();
    }

    private List<AuditEntry> query(String sql, List<Object> params) {
        return withConnection(c -> {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) {
                Object p = params.get(i);
                if (p instanceof List<?> list) {
                    ps.setArray(i + 1, c.createArrayOf("text", list.toArray()));
                } else {
                    ps.setObject(i + 1, p);
                }
            }
            List<AuditEntry> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new AuditEntry(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                            rs.getObject("actor_id", UUID.class), rs.getObject("subject_id", UUID.class),
                            rs.getObject("exchange_token_id", UUID.class),
                            rs.getObject("workload_trust_id", UUID.class), rs.getString("action"),
                            rs.getString("target_type"), rs.getString("target_id"), rs.getString("detail"),
                            rs.getTimestamp("created_at").toInstant(), rs.getString("data")));
                }
            }
            return out;
        }
        });
    }
}
