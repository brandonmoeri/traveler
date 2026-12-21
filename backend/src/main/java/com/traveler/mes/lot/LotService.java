package com.traveler.mes.lot;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.reference.PartNumber;
import com.traveler.mes.reference.PartNumberRepository;
import com.traveler.mes.trace.TraceDtos.TraceActionView;
import com.traveler.mes.trace.TraceDtos.TraceHoldRequest;
import com.traveler.mes.trace.TraceService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Received lots. Quarantining a lot can start a trace and hold every affected unit in the same step. */
@Service
@RequiredArgsConstructor
@Transactional
public class LotService {
    private final LotRepository lots;
    private final PartNumberRepository partNumbers;
    private final TraceService traces;
    private final AuditService audit;
    private final Clock clock;

    public record CreateLotRequest(@NotBlank String pn, @NotBlank @Size(max = 64) String lot,
                                   @Size(max = 128) String supplier, LocalDate receivedDate) {}

    /**
     * {@code startTrace} (default true): also hold every unit that still contains the lot, like
     * {@code POST /trace/holds}. {@code includeComplete}: hold finished units too.
     */
    public record QuarantineRequest(@NotBlank @Size(max = 400) String reason, Boolean startTrace,
                                    Boolean includeComplete) {}

    public record ReleaseRequest(@NotBlank @Size(max = 400) String reason) {}

    public record LotView(Long id, String pn, String lot, String supplier, LocalDate receivedDate, LotStatus status,
                          String quarantineReason, String quarantinedBy, Instant quarantinedAt) {}

    /** {@code trace} is null when no trace was requested or no unit needed holding. */
    public record QuarantineResult(LotView lot, TraceActionView trace) {}

    public LotView create(CreateLotRequest req, User actor) {
        PartNumber pn = partNumber(req.pn());
        String number = req.lot().trim();
        if (number.contains("|")) throw ApiException.invalid("VALIDATION_FAILED", "Lot numbers cannot contain '|'.");
        if (lots.findByPartNumberIdAndLotNumber(pn.getId(), number).isPresent()) {
            throw ApiException.conflict("DUPLICATE", "Lot " + number + " of " + pn.getPn() + " already exists.");
        }
        Lot l = new Lot();
        l.setPartNumber(pn);
        l.setLotNumber(number);
        l.setSupplier(req.supplier());
        l.setReceivedDate(req.receivedDate());
        l.setStatus(LotStatus.ACTIVE);
        l.setCreatedBy(actor);
        l.setCreatedAt(Instant.now(clock));
        lots.save(l);
        audit.record(actor, "lot", l.getId(), "received", Map.of("pn", pn.getPn(), "lot", number));
        return view(l);
    }

    public QuarantineResult quarantine(Long id, QuarantineRequest req, User actor) {
        Lot l = lot(id);
        if (l.getStatus() == LotStatus.QUARANTINED) {
            throw ApiException.conflict("LOT_ALREADY_QUARANTINED", "Lot " + l.getLotNumber() + " is already quarantined.");
        }
        l.setStatus(LotStatus.QUARANTINED);
        l.setQuarantineReason(req.reason());
        l.setQuarantinedBy(actor);
        l.setQuarantinedAt(Instant.now(clock));
        TraceActionView trace = null;
        if (!Boolean.FALSE.equals(req.startTrace())) {
            trace = traces.holdIfAny(new TraceHoldRequest(l.getPartNumber().getPn(), l.getLotNumber(),
                    "Lot quarantined: " + req.reason(), null, req.includeComplete()), l, actor).orElse(null);
        }
        Map<String, Object> data = new HashMap<>();
        data.put("reason", req.reason());
        if (trace != null) data.put("trace", trace.traceNumber());
        audit.record(actor, "lot", l.getId(), "quarantined", data);
        return new QuarantineResult(view(l), trace);
    }

    /** Lifts the quarantine. Traces already started are resolved unit by unit, as usual. */
    public LotView release(Long id, ReleaseRequest req, User actor) {
        Lot l = lot(id);
        if (l.getStatus() != LotStatus.QUARANTINED) {
            throw ApiException.conflict("LOT_NOT_QUARANTINED", "Lot " + l.getLotNumber() + " is not quarantined.");
        }
        l.setStatus(LotStatus.ACTIVE);
        audit.record(actor, "lot", l.getId(), "quarantine_released", Map.of("reason", req.reason()));
        return view(l);
    }

    @Transactional(readOnly = true)
    public List<LotView> list(String pn) {
        List<Lot> found = pn == null || pn.isBlank() ? lots.findAllByOrderByIdDesc()
                : lots.findByPartNumberIdOrderByIdDesc(partNumber(pn).getId());
        return found.stream().map(LotService::view).toList();
    }

    @Transactional(readOnly = true)
    public LotView get(Long id) {
        return view(lot(id));
    }

    private Lot lot(Long id) {
        return Nulls.find(lots, id, () -> ApiException.notFound("LOT_NOT_FOUND", "Lot " + id + " not found."));
    }

    private PartNumber partNumber(String pn) {
        return partNumbers.findByPn(pn.trim())
                .orElseThrow(() -> ApiException.notFound("PART_NUMBER_NOT_FOUND", "Part number " + pn + " not found."));
    }

    static LotView view(Lot l) {
        return new LotView(l.getId(), l.getPartNumber().getPn(), l.getLotNumber(), l.getSupplier(), l.getReceivedDate(),
                l.getStatus(), l.getQuarantineReason(),
                l.getQuarantinedBy() == null ? null : l.getQuarantinedBy().getUsername(), l.getQuarantinedAt());
    }
}
