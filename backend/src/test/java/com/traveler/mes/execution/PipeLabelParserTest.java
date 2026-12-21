package com.traveler.mes.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.traveler.mes.common.ApiException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class PipeLabelParserTest {
    private final LabelParser parser = new PipeLabelParser();


    @Test
    void lotLabel() {
        assertThat(parser.parse(" 100-2231|L5521 ")).isEqualTo(new LabelParser.PartLabel("100-2231", "L5521", null));
    }

    @Test
    void serializedLabel() {
        assertThat(parser.parse("200-0042|L0907|SN-1"))
                .isEqualTo(new LabelParser.PartLabel("200-0042", "L0907", "SN-1"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"100-2231", "|L1", "100-2231|", "a|b|", "a|b|c|d", "  |  "})
    void rejectsMalformed(String barcode) {
        assertThatThrownBy(() -> parser.parse(barcode))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("code", "BAD_BARCODE");
    }
}
