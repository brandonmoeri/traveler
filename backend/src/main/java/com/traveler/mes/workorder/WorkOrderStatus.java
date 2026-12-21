package com.traveler.mes.workorder;

/**
 * DRAFT (no units) → RELEASED (units created) → CLOSED (every unit complete, scrapped or cancelled; set
 * automatically). CANCELLED: only before any unit has started.
 */
public enum WorkOrderStatus { DRAFT, RELEASED, CLOSED, CANCELLED }
