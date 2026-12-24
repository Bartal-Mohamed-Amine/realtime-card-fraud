package io.github.bartal.cards.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bartal.cards.net.Switch;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Sends every decision to Kafka, from a queue: a slow Kafka must never make a shop wait. */
@Component
class Journal {
    private static final Logger LOG = LoggerFactory.getLogger(Journal.class);
    private final BlockingQueue<Switch.Report> queue = new ArrayBlockingQueue<>(50_000);
    private final LongAdder lost = new LongAdder();
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private Thread writer;

    Journal(KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    void add(Switch.Report report) {
        if (!queue.offer(report)) lost.increment();
    }

    long lost() {
        return lost.sum();
    }

    @PostConstruct
    void start() {
        writer = Thread.ofPlatform().name("journal").daemon().start(() -> {
            try {
                while (true) write(PaymentEvent.of(queue.take()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void write(PaymentEvent event) {
        try {
            // The card is the key, so the payments of one card stay in order
            kafka.send(App.DECISIONS, event.card(), json.writeValueAsString(event)).whenComplete((sent, problem) -> {
                if (problem != null) lost(problem);
            });
        } catch (KafkaException | JsonProcessingException e) {
            lost(e);
        }
    }

    private void lost(Throwable problem) {
        lost.increment();
        if (lost.sum() % 1000 == 1) LOG.warn("{} decisions could not be written to Kafka: {}", lost.sum(), problem.toString());
    }

    @PreDestroy
    void stop() {
        writer.interrupt();
    }
}
