package com.shortener.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepeatedTest;

import static org.assertj.core.api.Assertions.assertThat;

class Base62EncoderTest {

    @Test
    void encode_zero_returnsFirstAlphabetChar() {
        assertThat(Base62Encoder.encode(0)).isEqualTo("0");
    }

    @Test
    void encode_isDeterministic() {
        long value = 123456789L;
        assertThat(Base62Encoder.encode(value)).isEqualTo(Base62Encoder.encode(value));
    }

    @Test
    void encode_differentInputs_produceDifferentOutputs() {
        assertThat(Base62Encoder.encode(1L)).isNotEqualTo(Base62Encoder.encode(2L));
    }

    @RepeatedTest(20)
    void randomCode_hasRequestedLength() {
        String code = Base62Encoder.randomCode(7);
        assertThat(code).hasSize(7);
        assertThat(code).matches("[0-9A-Za-z]+");
    }

    @Test
    void randomCode_isReasonablyUnique_acrossManyCalls() {
        int n = 10_000;
        var codes = new java.util.HashSet<String>();
        for (int i = 0; i < n; i++) {
            codes.add(Base62Encoder.randomCode(7));
        }
        // With 62^7 possible codes, 10k draws should essentially never collide.
        assertThat(codes.size()).isEqualTo(n);
    }
}
