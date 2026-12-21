package com.traveler.mes.routing;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "step_measurement_specs")
@Getter @Setter @NoArgsConstructor
public class MeasurementSpec {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "routing_step_id")
    private RoutingStep step;
    private String name;
    private String unit;
    /** Hard limits: a reading outside them blocks the step and opens a defect. */
    private Double minValue;
    private Double maxValue;
    /** Optional warning limits (inside the hard ones): flagged, but the step may complete. */
    private Double warnMin;
    private Double warnMax;
    private boolean required = true;

    public LimitResult evaluate(double value) {
        if ((minValue != null && value < minValue) || (maxValue != null && value > maxValue)) return LimitResult.FAIL;
        if ((warnMin != null && value < warnMin) || (warnMax != null && value > warnMax)) return LimitResult.WARN;
        return LimitResult.PASS;
    }

    public String hardLimitsText() {
        return range(minValue, maxValue);
    }

    public String warnLimitsText() {
        return range(warnMin, warnMax);
    }

    private String range(Double lo, Double hi) {
        String u = unit == null ? "" : " " + unit;
        if (lo != null && hi != null) return lo + "–" + hi + u;
        if (lo != null) return "min " + lo + u;
        if (hi != null) return "max " + hi + u;
        return "no limits";
    }
}
