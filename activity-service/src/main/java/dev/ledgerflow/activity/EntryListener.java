package dev.ledgerflow.activity;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class EntryListener {
    private final JsonMapper json;
    private final ActivityService activity;
    private final MeterRegistry metrics;

    EntryListener(JsonMapper json, ActivityService activity, MeterRegistry metrics) {
        this.json = json;
        this.activity = activity;
        this.metrics = metrics;
    }

    @KafkaListener(topics = "${ledgerflow.activity.topic}")
    void on(String payload) {
        boolean isNew = activity.record(json.readValue(payload, AccountEntryPosted.class));
        metrics.counter("activity.events", "result", isNew ? "recorded" : "duplicate").increment();
    }
}
