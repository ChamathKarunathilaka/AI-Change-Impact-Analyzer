package dev.impact.service.ai;

/** Invalid model output or an evidence package that cannot be safely bounded. */
public class AIValidationException extends RuntimeException {
    private final String code;

    public AIValidationException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() { return code; }
}
