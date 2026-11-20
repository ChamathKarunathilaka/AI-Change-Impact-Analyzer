package dev.impact.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.impact.configuration.AIProperties;
import dev.impact.dto.AIDtos.ContextMetadata;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AIResponseValidatorTest {
    private final AIProperties config = new AIProperties(true, "test-key", "test-model",
            1000, 8000, 2, 2, 1024, 1000);
    private final AIResponseValidator validator = new AIResponseValidator(config, new ObjectMapper());
    private final AIContextBuilder.Context context = new AIContextBuilder.Context("{}", Set.of("E1"),
            Map.of(AIContextBuilder.targetKey("demo.Service", "DIRECT"), Set.of("E1")),
            new ContextMetadata(2, 1, 1, 0, 0, 1, false, false));

    @Test
    void acceptsOnlyAnImpactPresentInTheSuppliedContext() {
        assertEquals("demo.Service", validator.validate(report("DIRECT", "E1"), context)
                .impacts().getFirst().component());
        assertFailure("UNSUPPORTED_EVIDENCE", report("INDIRECT", "E1"));
        assertFailure("UNSUPPORTED_EVIDENCE", report("DIRECT", "E2"));
    }

    @Test
    void rejectsInvalidFieldTypesAndDuplicateJsonKeys() {
        assertFailure("INVALID_RESPONSE", report("DIRECT", "E1")
                .replace("\"category\":\"DIRECT\"", "\"category\":2"));
        assertFailure("INVALID_RESPONSE", report("DIRECT", "E1")
                .replace("\"risks\":[]", "\"risks\":[4]"));
        assertFailure("INVALID_RESPONSE", report("DIRECT", "E1")
                .replace("\"summary\":\"Review\"", "\"summary\":\"Review\",\"summary\":\"Again\""));
        assertFailure("INVALID_RESPONSE", report("DIRECT", "E1")
                .replace("\"assessment\":\"REVIEW_RECOMMENDED\"", "\"assessment\":\"CERTAIN_FAILURE\""));
    }

    @Test
    void rejectsOversizedAndUnjustifiedClaims() {
        assertFailure("INVALID_RESPONSE", report("DIRECT", "E1")
                .replace("\"summary\":\"Review\"", "\"summary\":\"" + "x".repeat(1100) + "\""));
        assertFailure("INVALID_RESPONSE", report("DIRECT", "E1")
                .replace("\"summary\":\"Review\"", "\"summary\":\"This is definitely broken\""));
    }

    private void assertFailure(String expectedCode, String response) {
        assertEquals(expectedCode,
                assertThrows(AIValidationException.class, () -> validator.validate(response, context)).code());
    }

    private static String report(String category, String evidenceReference) {
        return "{\"summary\":\"Review\",\"impacts\":[{\"component\":\"demo.Service\",\"category\":\""
                + category + "\",\"assessment\":\"REVIEW_RECOMMENDED\",\"reason\":\"Review the service\","
                + "\"evidenceReferences\":[\"" + evidenceReference + "\"],\"certainty\":\"SUPPORTED_BY_EVIDENCE\"}],"
                + "\"risks\":[],\"recommendedTests\":[],\"manualReviewAreas\":[],\"uncertainties\":[]}";
    }
}
