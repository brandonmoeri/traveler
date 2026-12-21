package com.traveler.mes.workorder;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SerialNumberFormatTest {
    @Test
    void zeroPadsToSixDigitsAndGrowsBeyond() {
        assertThat(SerialNumberService.format("SAT", 142)).isEqualTo("SAT-000142");
        assertThat(SerialNumberService.format("SAT", 1_234_567)).isEqualTo("SAT-1234567");
    }
}
