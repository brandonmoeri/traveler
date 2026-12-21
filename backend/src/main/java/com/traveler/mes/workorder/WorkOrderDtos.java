package com.traveler.mes.workorder;

import com.traveler.mes.unit.UnitStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class WorkOrderDtos {
    private WorkOrderDtos() {}

    public static final int MAX_QUANTITY = 5000;

    public record CreateRequest(@NotNull Long productId, @Min(1) @Max(MAX_QUANTITY) int quantity) {}

    public record QuantityRequest(@Min(1) @Max(MAX_QUANTITY) int quantity) {}

    public record ReasonRequest(@NotBlank @Size(max = 512) String reason) {}

    public record WorkOrderView(Long id, String woNumber, Long productId, String productPn, String productName,
                                Long routingId, Integer routingVersion, int quantity, WorkOrderStatus status,
                                String createdBy, Instant createdAt, String releasedBy, Instant releasedAt,
                                boolean closedEarly, String closedBy, Instant closedAt, String closeReason,
                                String firstSerial, String lastSerial, Map<UnitStatus, Long> unitCounts,
                                List<UnitRow> units) {}

    public record UnitRow(String serial, UnitStatus status, Integer stepSeq, String stepName, String stationCode) {}
}
