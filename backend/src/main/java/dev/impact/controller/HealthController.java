package dev.impact.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
public class HealthController {
    public record Health(String status, String application, Instant time) {}

    @GetMapping("/api/health")
    public Health health() {
        return new Health("UP", "AI Change Impact Analyzer", Instant.now());
    }
}
