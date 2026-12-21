package com.traveler.mes.testing;

import static com.traveler.mes.testing.TestResultController.TestResultView;

import com.traveler.mes.common.ApiException;
import com.traveler.mes.reference.Station;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.unit.UnitService;
import com.traveler.mes.unit.UnitStatus;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TestResultIngestService {
    private final ApiKeyService apiKeys;
    private final TestResultRepository results;
    private final UnitService units;

    /**
     * Synchronous checks before a result is queued.
     * @return true if this eventId was already processed (a harmless redelivery)
     */
    public boolean validate(String apiKey, TestResultEvent event) {
        Station station = apiKeys.authenticate(apiKey);
        if (event.schemaVersion() != 1) {
            throw ApiException.invalid("UNSUPPORTED_SCHEMA_VERSION",
                    "schemaVersion " + event.schemaVersion() + " is not supported.");
        }
        if (!station.getCode().equals(event.stationId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "STATION_MISMATCH",
                    "This key belongs to " + station.getCode() + ", not " + event.stationId() + ".");
        }
        if (results.existsByEventId(event.eventId())) {
            return true;
        }
        Unit unit = units.bySerial(event.unitSerial());
        if (unit.getStatus() == UnitStatus.ON_HOLD) {
            throw ApiException.conflict("UNIT_ON_HOLD", unit.getSerial() + " is on hold.");
        }
        String reject = TestResultProcessor.rejectReason(unit, station);
        if (reject != null) {
            throw ApiException.conflict("UNIT_NOT_AT_STATION", reject + ".");
        }
        return false;
    }

    public List<TestResultView> forUnit(String serial) {
        return results.findByUnitIdOrderByIdAsc(units.bySerial(serial).getId()).stream()
                .map(r -> new TestResultView(r.getId(), r.getEventId(), r.getStation().getCode(),
                        r.getRoutingStep() == null ? null : r.getRoutingStep().getSeq(),
                        r.getProcedureName() == null ? null : r.getProcedureName() + " rev " + r.getProcedureRevision(),
                        r.getAttempt(), r.getResult().name(), r.getOutcome(), r.getRejectReason(), r.getEquipmentId(),
                        r.getEquipmentFirmware(), r.getCompletedAt(), r.getReceivedAt()))
                .toList();
    }
}
