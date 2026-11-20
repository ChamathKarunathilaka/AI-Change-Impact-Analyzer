package dev.impact.service.ai;

/** Safe, stable provider failure information; never contains a prompt, response body, or API key. */
public class AIProviderException extends RuntimeException {
    private final String failureCode;
    private final String requestId;

    public AIProviderException(String failureCode, String message) {
        this(failureCode, message, null);
    }

    public AIProviderException(String failureCode, String message, String requestId) {
        super(message);
        this.failureCode = failureCode;
        this.requestId = requestId;
    }

    public String failureCode() { return failureCode; }

    public String requestId() { return requestId; }

    public String getFailureCode() { return failureCode; }

    public String getRequestId() { return requestId; }
}
