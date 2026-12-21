package com.traveler.mes.testing;

/**
 * PASSED: step completed, unit moved on. RETEST_ALLOWED: a FAIL within the station's automatic retests.
 * DEFECT_OPENED: a FAIL beyond them. REJECTED: the unit was no longer at that test step when processed.
 */
public enum TestResultOutcome { PASSED, RETEST_ALLOWED, DEFECT_OPENED, REJECTED }
