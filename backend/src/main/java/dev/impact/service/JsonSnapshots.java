package dev.impact.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Versioned DTO snapshots preserve evidence even when Step 4 replaces generated symbol IDs. */
@Component
public class JsonSnapshots {
    private final ObjectMapper mapper;
    public JsonSnapshots(ObjectMapper mapper) { this.mapper=mapper; }
    public String write(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch(Exception e) { throw new IllegalStateException("Could not serialize analysis snapshot.",e); }
    }
    public <T> T read(String value,Class<T> type) {
        try { return mapper.readValue(value,type); }
        catch(Exception e) { throw new IllegalStateException("Could not read analysis snapshot.",e); }
    }
}
