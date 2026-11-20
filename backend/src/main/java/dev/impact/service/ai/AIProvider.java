package dev.impact.service.ai;

/** A provider returns generated text; callers validate its explanation against saved evidence. */
public interface AIProvider {
    String provider();

    ProviderResponse generate(String systemPrompt, String userPrompt, int maxOutputTokens);

    record ProviderResponse(String text, String requestId) {}
}
