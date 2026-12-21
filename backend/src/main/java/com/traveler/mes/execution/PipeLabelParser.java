package com.traveler.mes.execution;

import com.traveler.mes.common.ApiException;
import org.springframework.stereotype.Component;

/** {@code PN|LOT} or {@code PN|LOT|SERIAL}, fields trimmed. Example: {@code 200-0042|L0907|SN-88812}. */
@Component
public class PipeLabelParser implements LabelParser {

    @Override
    public PartLabel parse(String scanned) {
        String[] f = scanned == null ? new String[0] : scanned.trim().split("\\|", -1);
        if (f.length < 2 || f.length > 3 || f[0].isBlank() || f[1].isBlank()
                || (f.length == 3 && f[2].isBlank())) {
            throw ApiException.invalid("BAD_BARCODE",
                    "Could not read that part label. Expected PART|LOT or PART|LOT|SERIAL.");
        }
        return new PartLabel(f[0].trim(), f[1].trim(), f.length == 3 ? f[2].trim() : null);
    }
}
