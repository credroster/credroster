package dev.credroster.audit;

import io.micronaut.data.model.Pageable;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Writes audit entries. Calls made inside a transaction (e.g. from a service method annotated
 * {@code @Transactional}) join it, so an action never commits without its audit entry.
 */
@Singleton
public class AuditService {

    private final AuditRepository repository;
    private final ObjectMapper json;
    private final Clock clock;

    public AuditService(AuditRepository repository, ObjectMapper json, Clock clock) {
        this.repository = repository;
        this.json = json;
        this.clock = clock;
    }

    public void record(AuditEvent e) {
        repository.save(new AuditEntry(UUID.randomUUID(), e.organizationId, e.actorId, e.subjectId, e.exchangeTokenId,
                e.workloadTrustId, e.action.name(), e.targetType, e.targetId, e.detail, clock.instant(),
                e.data.isEmpty() ? null : write(e)));
    }

    private String write(AuditEvent e) {
        try {
            return json.writeValueAsString(e.data);
        } catch (IOException ex) {
            throw new IllegalArgumentException("audit data for " + e.action + " cannot be written as JSON", ex);
        }
    }

    public List<AuditEntry> recent(UUID organizationId, int limit) {
        return repository.findByOrganizationIdOrderByCreatedAtDesc(organizationId, Pageable.from(0, limit))
                .getContent();
    }

    public List<AuditEntry> forSubject(UUID organizationId, UUID subjectId) {
        return repository.findByOrganizationIdAndSubjectIdOrderByCreatedAtDesc(organizationId, subjectId);
    }

    public List<AuditEntry> byActor(UUID organizationId, UUID actorId) {
        return repository.findByOrganizationIdAndActorIdOrderByCreatedAtDesc(organizationId, actorId);
    }
}
