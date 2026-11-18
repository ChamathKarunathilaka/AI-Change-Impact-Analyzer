package dev.impact.service;

import dev.impact.configuration.IngestionProperties;

import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class SourcePolicy {
    private static final Map<String, String> LANGUAGES =
            Map.ofEntries(
                    Map.entry("java", "Java"),
                    Map.entry("js", "JavaScript"),
                    Map.entry("jsx", "JavaScript"),
                    Map.entry("ts", "TypeScript"),
                    Map.entry("tsx", "TypeScript"),
                    Map.entry("py", "Python"),
                    Map.entry("kt", "Kotlin"),
                    Map.entry("go", "Go"),
                    Map.entry("rs", "Rust"),
                    Map.entry("c", "C"),
                    Map.entry("h", "C/C++"),
                    Map.entry("cpp", "C++"),
                    Map.entry("cs", "C#"),
                    Map.entry("rb", "Ruby"),
                    Map.entry("php", "PHP"),
                    Map.entry("html", "HTML"),
                    Map.entry("css", "CSS"),
                    Map.entry("scss", "SCSS"),
                    Map.entry("sql", "SQL"),
                    Map.entry("sh", "Shell"));
    private final IngestionProperties config;

    public SourcePolicy(IngestionProperties config) {
        this.config = config;
    }

    public boolean ignored(String name) {
        return config.ignoredDirectories().stream().anyMatch(n -> n.equalsIgnoreCase(name));
    }

    public String extension(String path) {
        int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public String language(String path) {
        return LANGUAGES.get(extension(path));
    }
}
