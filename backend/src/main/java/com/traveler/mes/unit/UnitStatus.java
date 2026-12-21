package com.traveler.mes.unit;

/**
 * QUEUED → (first scan) IN_PROCESS → COMPLETE after the last step.
 * ON_HOLD while the unit has at least one active hold. SCRAPPED and CANCELLED are terminal;
 * CANCELLED units never started (work order cancelled, closed early or reduced).
 */
public enum UnitStatus { QUEUED, IN_PROCESS, ON_HOLD, COMPLETE, SCRAPPED, CANCELLED }
