package com.github.fahad_charolia.pulseHook.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiKeyParserTest {

    private final ApiKeyParser parser = new ApiKeyParser();

    @Test
    void validKey_isSplitIntoParts() {
        ApiKeyParser.ParsedApiKey key = parser.parse("Bearer pk_live_abcDEF123456_the-secret_part");
        assertThat(key.environment()).isEqualTo("live");
        assertThat(key.prefix()).isEqualTo("abcDEF123456");
        assertThat(key.secret()).isEqualTo("the-secret_part");
        assertThat(key.fullKey()).isEqualTo("pk_live_abcDEF123456_the-secret_part");
    }

    @Test
    void testEnvironment_isAccepted() {
        assertThat(parser.parse("Bearer pk_test_123456789abc_s").environment()).isEqualTo("test");
    }

    @Test
    void surroundingWhitespaceAfterBearer_isTrimmed() {
        assertThat(parser.parse("Bearer   pk_test_123456789abc_s  ").fullKey()).isEqualTo("pk_test_123456789abc_s");
    }

    @Test
    void missingHeader_isRejected() {
        assertThatThrownBy(() -> parser.parse(null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Missing");
    }

    @Test
    void wrongScheme_isRejected() {
        assertThatThrownBy(() -> parser.parse("Basic pk_test_123456789abc_s"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Invalid Authorization");
    }

    @Test
    void malformedKeys_areRejected() {
        for (String bad : new String[]{
                "Bearer garbage",
                "Bearer pk_prod_123456789abc_s",   // unknown environment
                "Bearer pk_test_short_s",          // prefix not 12 chars
                "Bearer pk_test_123456789abc_",    // empty secret
                "Bearer pk_test_123456789ab!_s"}) { // illegal character
            assertThatThrownBy(() -> parser.parse(bad))
                    .as(bad).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Malformed");
        }
    }
}
