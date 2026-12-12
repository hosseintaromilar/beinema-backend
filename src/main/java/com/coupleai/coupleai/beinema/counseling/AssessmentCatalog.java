package com.coupleai.coupleai.beinema.counseling;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class AssessmentCatalog {
    private final Map<String, Definition> definitions;

    public record Item(String id, String text, String domain, boolean reverse) {}
    public record Definition(String id, String version, int scoringVersion, String title, String kind,
                             String source, String validationStatus, List<String> options, List<Item> items) {}

    public AssessmentCatalog(ObjectMapper mapper) {
        try (var stream = getClass().getClassLoader().getResourceAsStream("kb/assessment-bank.json")) {
            if (stream == null) throw new IllegalStateException("Assessment bank missing");
            JsonNode root = mapper.readTree(stream);
            Map<String, Definition> loaded = new LinkedHashMap<>();
            for (JsonNode node : root.path("assessments")) {
                List<Item> items = new java.util.ArrayList<>();
                for (JsonNode item : node.path("items")) {
                    items.add(new Item(item.path("id").asText(), item.path("text").asText(),
                            item.path("domain").asText(), item.path("reverse").asBoolean(false)));
                }
                List<String> options = new java.util.ArrayList<>();
                node.path("options").forEach(option -> options.add(option.asText()));
                Definition definition = new Definition(node.path("id").asText(), node.path("version").asText(),
                        node.path("scoringVersion").asInt(), node.path("title").asText(), node.path("kind").asText(),
                        node.path("source").asText(), node.path("validationStatus").asText(),
                        List.copyOf(options), List.copyOf(items));
                if (definition.items().isEmpty() || definition.options().size() != 5
                        || loaded.putIfAbsent(definition.id(), definition) != null)
                    throw new IllegalStateException("Invalid assessment bank: " + definition.id());
            }
            definitions = java.util.Collections.unmodifiableMap(loaded);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read assessment bank", e);
        }
    }

    public List<Definition> all() { return List.copyOf(definitions.values()); }
    public Optional<Definition> find(String id) { return Optional.ofNullable(definitions.get(id)); }
}
