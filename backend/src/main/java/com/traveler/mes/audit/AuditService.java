package com.traveler.mes.audit;

import org.springframework.lang.NonNull;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.traveler.mes.auth.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tamper-evident audit log.
 *
 * <p>Entries are buffered per transaction and written just before it commits: the writer locks the chain head,
 * gives each entry the next {@code seq}, the previous entry's hash, and
 * {@code hash = SHA-256(seq|prevHash|at|actorId|entityType|entityId|action|data)}. The rows still commit or roll
 * back with the change they describe. Taking the head lock only at commit keeps lock order the same for every
 * writer (business rows first, head last).
 *
 * <p>On PostgreSQL the application's DB role cannot UPDATE or DELETE {@code audit_log} (V3_1 grants).
 */
@Service
@RequiredArgsConstructor
public class AuditService {
    public static final String GENESIS = "0".repeat(64);
    @NonNull
    private static final Object BUFFER_KEY = new Object();

    private final AuditRepository repo;
    private final EntityManager em;
    private final ObjectMapper json;
    private final Clock clock;

    /** Must run inside the caller's transaction. {@code actor} null = the system (e.g. a test station). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(User actor, String entityType, Long entityId, String action, Map<String, ?> data) {
        buffer().add(new AuditEntry(Instant.now(clock).truncatedTo(ChronoUnit.MICROS),
                actor == null ? null : actor.getId(), entityType, entityId, action, toJson(data)));
    }

    @SuppressWarnings("unchecked")
    private List<AuditEntry> buffer() {
        List<AuditEntry> buf = (List<AuditEntry>) TransactionSynchronizationManager.getResource(BUFFER_KEY);
        if (buf == null) {
            List<AuditEntry> created = new ArrayList<>();
            TransactionSynchronizationManager.bindResource(BUFFER_KEY, created);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    append(created);
                }

                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(BUFFER_KEY);
                }
            });
            buf = created;
        }
        return buf;
    }

    private void append(List<AuditEntry> entries) {
        if (entries.isEmpty()) return;
        AuditChainHead head = em.find(AuditChainHead.class, 1, LockModeType.PESSIMISTIC_WRITE);
        long seq = head.getLastSeq();
        String prev = head.getLastHash();
        for (AuditEntry e : entries) {
            e.setSeq(++seq);
            e.setPrevHash(prev);
            e.setHash(hash(e));
            em.persist(e);
            prev = e.getHash();
        }
        head.setLastSeq(seq);
        head.setLastHash(prev);
        entries.clear();
    }

    static String hash(AuditEntry e) {
        String canonical = String.join("|", String.valueOf(e.getSeq()), e.getPrevHash(), e.getAt().toString(),
                String.valueOf(e.getActorId()), e.getEntityType(), String.valueOf(e.getEntityId()), e.getAction(),
                e.getData() == null ? "" : e.getData());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // ------------------------------------------------------------------ reading and verifying
    @Transactional(readOnly = true)
    public List<AuditView> history(String entityType, Long entityId) {
        return repo.findByEntityTypeAndEntityIdOrderByIdAsc(entityType, entityId).stream()
                .map(a -> new AuditView(a.getId(), a.getSeq(), a.getAt(),
                        a.getActor() == null ? null : a.getActor().getUsername(),
                        a.getEntityType(), a.getEntityId(), a.getAction(), a.getData()))
                .toList();
    }

    /**
     * Walks the whole chain in seq order. Detects edited rows (hash mismatch), deleted or reordered rows
     * (seq gap / prev-hash mismatch) and a truncated tail (chain shorter than the head says).
     */
    @Transactional(readOnly = true)
    public ChainReport verify() {
        AuditChainHead head = em.find(AuditChainHead.class, 1);
        long expectedSeq = 1;
        String prev = GENESIS;
        long checked = 0;
        long after = 0;
        while (true) {
            List<AuditEntry> page = repo.chainAfter(after, PageRequest.of(0, 1000));
            if (page.isEmpty()) break;
            for (AuditEntry e : page) {
                String problem = null;
                if (e.getSeq() != expectedSeq) problem = "missing entry: expected seq " + expectedSeq;
                else if (!prev.equals(e.getPrevHash())) problem = "previous-hash link broken";
                else if (!hash(e).equals(e.getHash())) problem = "entry contents changed";
                if (problem != null) {
                    return new ChainReport(false, checked, head.getLastSeq(), repo.countBySeqIsNull(),
                            new Break(e.getSeq(), e.getId(), problem));
                }
                prev = e.getHash();
                expectedSeq++;
                checked++;
                after = e.getSeq();
            }
        }
        if (checked != head.getLastSeq() || !prev.equals(head.getLastHash())) {
            return new ChainReport(false, checked, head.getLastSeq(), repo.countBySeqIsNull(),
                    new Break(checked + 1, null, "chain ends before the recorded head (entries removed)"));
        }
        return new ChainReport(true, checked, head.getLastSeq(), repo.countBySeqIsNull(), null);
    }

    private String toJson(Map<String, ?> data) {
        try {
            return data == null || data.isEmpty() ? null : json.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public record AuditView(Long id, Long seq, Instant at, String actor, String entityType, Long entityId,
                            String action, String data) {}

    /** {@code unchained}: rows written before the chain existed (not verifiable). */
    public record ChainReport(boolean valid, long checked, long headSeq, long unchained, Break firstBreak) {}

    public record Break(Long seq, Long id, String problem) {}
}
