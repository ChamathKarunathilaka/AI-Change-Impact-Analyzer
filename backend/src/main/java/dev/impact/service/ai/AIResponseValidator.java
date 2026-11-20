package dev.impact.service.ai;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.impact.configuration.AIProperties;
import dev.impact.dto.AIDtos;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rejects malformed and ungrounded model output before it can be persisted as a report. */
@Component
public class AIResponseValidator {
    private static final Set<String> REPORT_FIELDS = Set.of("summary", "impacts", "risks",
            "recommendedTests", "manualReviewAreas", "uncertainties");
    private static final Set<String> IMPACT_FIELDS = Set.of("component", "category", "assessment",
            "reason", "evidenceReferences", "certainty");
    private static final Set<String> ASSESSMENTS = Set.of("REVIEW_RECOMMENDED", "TEST_RECOMMENDED",
            "CONTEXT_ONLY", "INSUFFICIENT_EVIDENCE");
    private static final Set<String> CERTAINTIES = Set.of("SUPPORTED_BY_EVIDENCE", "PLAUSIBLE",
            "INSUFFICIENT_EVIDENCE");
    private static final Pattern REFERENCE = Pattern.compile("\\bE[1-9][0-9]*\\b");
    private static final Pattern UNSUPPORTED_CERTAINTY = Pattern.compile(
            "(?i)\\b(?:definitely|certainly|guaranteed)\\s+(?:broken|breaks?|fails?|failure|causes?)\\b"
                    + "|\\b(?:confidence|certainty|probability)\\s*[:=]?\\s*[0-9]{1,3}\\s*%"
                    + "|\\b[0-9]{1,3}\\s*%\\s*(?:confidence|certain|likely)\\b");

    private final AIProperties config;
    private final ObjectMapper mapper;

    public AIResponseValidator(AIProperties config, ObjectMapper mapper) {
        this.config = config;
        this.mapper = mapper;
    }

    public AIDtos.AIImpactReport validate(String raw, AIContextBuilder.Context context) {
        if (context == null)
            throw invalid("The supplied evidence context is missing.");
        JsonNode root = parse(raw);
        exactFields(root, REPORT_FIELDS, "report");
        String summary = text(root, "summary", 1_200);
        List<AIDtos.AIImpact> impacts = impacts(root.get("impacts"), context);
        List<String> risks = strings(root.get("risks"), "risks", 20, 500, context);
        List<String> tests = strings(root.get("recommendedTests"), "recommendedTests", 20, 500, context);
        List<String> review = strings(root.get("manualReviewAreas"), "manualReviewAreas", 20, 500, context);
        List<String> uncertainties = strings(root.get("uncertainties"), "uncertainties", 20, 500, context);
        checkTextGrounding(summary, context);
        return new AIDtos.AIImpactReport(summary, impacts, risks, tests, review, uncertainties);
    }

    private JsonNode parse(String raw) {
        if (raw == null || raw.isBlank()) throw invalid("AI response is empty.");
        if (raw.length() > config.maxResponseChars()) throw invalid("AI response exceeds the configured size limit.");
        try (JsonParser parser = mapper.getFactory().createParser(raw)) {
            parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            JsonNode root = mapper.readTree(parser);
            if (root == null || parser.nextToken() != null) throw invalid("AI response must contain one JSON object.");
            return root;
        } catch (AIValidationException e) {
            throw e;
        } catch (IOException e) {
            throw invalid("AI response is not valid JSON.");
        }
    }

    private List<AIDtos.AIImpact> impacts(JsonNode node, AIContextBuilder.Context context) {
        if (node == null || !node.isArray()) throw invalid("impacts must be an array.");
        if (node.size() > config.maxImpacts() || node.size() > context.metadata().selectedImpacts())
            throw invalid("impacts contains more entries than the supplied context allows.");
        List<AIDtos.AIImpact> values = new ArrayList<>();
        Set<String> seenTargets = new HashSet<>();
        for (JsonNode entry : node) {
            exactFields(entry, IMPACT_FIELDS, "impact");
            String component = text(entry, "component", 240);
            String category = text(entry, "category", 30);
            String target = AIContextBuilder.targetKey(component, category);
            Set<String> allowed = context.evidenceByTarget().get(target);
            if (allowed == null)
                throw new AIValidationException("UNSUPPORTED_EVIDENCE", "AI response names an impact absent from the supplied context.");
            if (!seenTargets.add(target)) throw invalid("AI response repeats an impact component and category.");
            String assessment = text(entry, "assessment", 40);
            if (!ASSESSMENTS.contains(assessment)) throw invalid("Impact assessment must use an allowed review label.");
            String reason = text(entry, "reason", 800);
            checkTextGrounding(reason, allowed);
            String certainty = text(entry, "certainty", 40);
            if (!CERTAINTIES.contains(certainty)) throw invalid("Impact certainty must use an allowed evidence label.");
            JsonNode refs = entry.get("evidenceReferences");
            if (refs == null || !refs.isArray() || refs.isEmpty() || refs.size() > 20)
                throw invalid("Each impact must cite one to twenty evidence references.");
            List<String> references = new ArrayList<>();
            Set<String> seenRefs = new HashSet<>();
            for (JsonNode ref : refs) {
                if (!ref.isTextual()) throw invalid("Evidence references must be strings.");
                String id = ref.textValue();
                if (!context.evidenceIds().contains(id) || !allowed.contains(id))
                    throw new AIValidationException("UNSUPPORTED_EVIDENCE", "AI response cites evidence absent from this impact's context.");
                if (!seenRefs.add(id)) throw invalid("AI response repeats an evidence reference.");
                references.add(id);
            }
            values.add(new AIDtos.AIImpact(component, category, assessment, reason,
                    List.copyOf(references), certainty));
        }
        return List.copyOf(values);
    }

    private List<String> strings(JsonNode node, String name, int maxItems, int maxChars,
                                 AIContextBuilder.Context context) {
        if (node == null || !node.isArray()) throw invalid(name + " must be an array.");
        if (node.size() > maxItems) throw invalid(name + " contains too many entries.");
        List<String> values = new ArrayList<>();
        for (JsonNode value : node) {
            if (!value.isTextual() || value.textValue().isBlank() || value.textValue().length() > maxChars)
                throw invalid(name + " entries must be short, nonblank strings.");
            checkTextGrounding(value.textValue(), context);
            values.add(value.textValue());
        }
        return List.copyOf(values);
    }

    private void checkTextGrounding(String value, AIContextBuilder.Context context) {
        checkTextGrounding(value, context.evidenceIds());
    }

    private void checkTextGrounding(String value, Set<String> allowedEvidence) {
        if (UNSUPPORTED_CERTAINTY.matcher(value).find())
            throw invalid("AI response makes an unsupported certainty claim.");
        Matcher matcher = REFERENCE.matcher(value);
        while (matcher.find()) if (!allowedEvidence.contains(matcher.group()))
            throw new AIValidationException("UNSUPPORTED_EVIDENCE", "AI response mentions evidence outside the allowed context.");
    }

    private static void exactFields(JsonNode node, Set<String> required, String name) {
        if (node == null || !node.isObject()) throw invalid(name + " must be an object.");
        Set<String> actual = new HashSet<>();
        node.fieldNames().forEachRemaining(actual::add);
        if (!actual.equals(required)) throw invalid(name + " has missing or unexpected fields.");
    }

    private static String text(JsonNode node, String field, int maxChars) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.textValue().isBlank()
                || value.textValue().length() > maxChars)
            throw invalid(field + " must be a nonblank string within its size limit.");
        return value.textValue();
    }

    private static AIValidationException invalid(String message) {
        return new AIValidationException("INVALID_RESPONSE", message);
    }
}
