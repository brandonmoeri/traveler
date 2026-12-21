package com.traveler.mes.execution;

/**
 * Reads a scanned part label into part number, lot and (optional) serial. v1 ships {@link PipeLabelParser}
 * ({@code PN|LOT|SERIAL}); a GS1 parser (AI 01/240 + 10 + 21 in one code) can be added as a second bean.
 */
public interface LabelParser {
    record PartLabel(String pn, String lot, String serial) {}

    /** @throws com.traveler.mes.common.ApiException {@code BAD_BARCODE} when the label cannot be read */
    PartLabel parse(String scanned);
}
