package dev.credroster.audit;

import dev.credroster.adminapi.AdminApiKeyService;
import dev.credroster.exchange.ExchangeToken;
import dev.credroster.exchange.ExchangeTokenRepository;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.workload.WorkloadTrust;
import dev.credroster.workload.WorkloadTrustRepository;
import jakarta.inject.Singleton;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Turns audit entries into {@link AuditRecord}s, naming who acted and who was acted on from current rows (with ids
 * always present, so a renamed or deleted person still matches by id). Make one {@link Names} per organization and
 * batch of entries; it looks each person, token and policy up once.
 */
@Singleton
public class AuditFormatter {

    private final OrganizationService organizations;
    private final ExchangeTokenRepository tokens;
    private final WorkloadTrustRepository policies;

    public AuditFormatter(OrganizationService organizations, ExchangeTokenRepository tokens,
                          WorkloadTrustRepository policies) {
        this.organizations = organizations;
        this.tokens = tokens;
        this.policies = policies;
    }

    /** Lookups for one organization. */
    public Names names(Organization org) {
        Map<UUID, OrganizationUser> users = organizations.allUsers(org.id()).stream()
                .collect(Collectors.toMap(OrganizationUser::id, Function.identity(), (a, b) -> a));
        Map<UUID, String> policyNames = policies.findByOrganizationIdOrderByName(org.id()).stream()
                .collect(Collectors.toMap(WorkloadTrust::id, WorkloadTrust::name, (a, b) -> a));
        return new Names(org, users, policyNames, new HashMap<>());
    }

    public final class Names {
        private final Organization org;
        private final Map<UUID, OrganizationUser> users;
        private final Map<UUID, String> policyNames;
        private final Map<UUID, String> tokenNames;

        private Names(Organization org, Map<UUID, OrganizationUser> users, Map<UUID, String> policyNames,
                      Map<UUID, String> tokenNames) {
            this.org = org;
            this.users = users;
            this.policyNames = policyNames;
            this.tokenNames = tokenNames;
        }

        public AuditRecord format(AuditEntry e) {
            Map<String, Object> data = AuditData.parse(e.data());
            return new AuditRecord(e.id().toString(), e.createdAt(), org.code(), e.action(),
                    AuditReader.severity(e).label(), actor(e), party(e.subjectId()),
                    e.targetType() == null && e.targetId() == null ? null
                            : new AuditRecord.Target(e.targetType(), e.targetId()),
                    data.isEmpty() ? null : data, e.detail(), AuditRecord.SCHEMA);
        }

        public List<AuditRecord> format(List<AuditEntry> entries) {
            return entries.stream().map(this::format).toList();
        }

        private AuditRecord.Actor actor(AuditEntry e) {
            if (e.exchangeTokenId() != null) {
                String name = tokenNames.computeIfAbsent(e.exchangeTokenId(), id -> tokens.findById(id)
                        .map(ExchangeToken::application).orElse(id.toString()));
                return new AuditRecord.Actor("token", e.exchangeTokenId().toString(), name);
            }
            if (e.workloadTrustId() != null) {
                String name = policyNames.getOrDefault(e.workloadTrustId(), e.workloadTrustId().toString());
                return new AuditRecord.Actor("workload", e.workloadTrustId().toString(), "workload: " + name);
            }
            if (e.actorId() == null) {
                return new AuditRecord.Actor("credroster", null, "Credroster");
            }
            OrganizationUser user = users.get(e.actorId());
            if (user == null) {
                return new AuditRecord.Actor("person", e.actorId().toString(), e.actorId().toString());
            }
            String type = switch (user.type()) {
                case SYSTEM -> user.name().startsWith(AdminApiKeyService.ACTOR_PREFIX) ? "api-key" : "system";
                case IDENTITY -> "identity";
                default -> "person";
            };
            return new AuditRecord.Actor(type, user.id().toString(), user.name());
        }

        private AuditRecord.Party party(UUID id) {
            if (id == null) {
                return null;
            }
            OrganizationUser user = users.get(id);
            return new AuditRecord.Party(id.toString(), user == null ? id.toString() : user.name());
        }
    }
}
