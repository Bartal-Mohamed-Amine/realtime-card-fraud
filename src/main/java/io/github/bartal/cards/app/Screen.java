package io.github.bartal.cards.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.http.MediaType;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** The live screen. It reads Kafka, like any other service of the bank could. */
@RestController
class Screen {
    record Frame(List<PaymentEvent> payments, long seen, long refused, double refusedDirhams, long blind, double perSecond, double middleMillis, double slowMillis, Demo.Score score) {
    }

    private static final int SHOWN = 12;
    private final List<SseEmitter> viewers = new CopyOnWriteArrayList<>();
    private final Deque<PaymentEvent> recent = new ArrayDeque<>();
    private final long[] micros = new long[2000];
    private final ObjectMapper json;
    private final Demo demo;
    private long seen, refused, blind, seenBefore, timeBefore = System.nanoTime();
    private double refusedDirhams;

    Screen(ObjectMapper json, Demo demo) {
        this.json = json;
        this.demo = demo;
    }

    @KafkaListener(topics = App.DECISIONS)
    synchronized void read(String text) throws JsonProcessingException {
        PaymentEvent event = json.readValue(text, PaymentEvent.class);
        micros[(int) (seen++ % micros.length)] = event.micros();
        if (event.blind()) blind++;
        if (event.answer().equals("SUSPECTED_FRAUD")) {
            refused++;
            refusedDirhams += event.dirhams();
        }
        recent.addLast(event);
        // Refused payments are rare and are what people came for: drop the oldest approved one first
        if (recent.size() > SHOWN) forgetOne();
    }

    private void forgetOne() {
        long shownRefused = recent.stream().filter(event -> !event.answer().equals("APPROVED")).count();
        if (shownRefused <= SHOWN / 2) {
            for (Iterator<PaymentEvent> events = recent.iterator(); events.hasNext(); ) {
                if (events.next().answer().equals("APPROVED")) {
                    events.remove();
                    return;
                }
            }
        }
        recent.removeFirst();
    }

    @GetMapping(path = "/api/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter live() {
        SseEmitter viewer = new SseEmitter(0L);
        viewer.onCompletion(() -> viewers.remove(viewer));
        viewer.onError(problem -> viewers.remove(viewer));
        viewers.add(viewer);
        return viewer;
    }

    @Scheduled(fixedRate = 500)
    void draw() {
        Frame frame = frame();
        for (SseEmitter viewer : viewers) {
            try {
                viewer.send(frame, MediaType.APPLICATION_JSON);
            } catch (IOException | IllegalStateException e) {
                viewers.remove(viewer);
            }
        }
    }

    synchronized Frame frame() {
        long now = System.nanoTime();
        double perSecond = (seen - seenBefore) * 1e9 / Math.max(1, now - timeBefore);
        seenBefore = seen;
        timeBefore = now;
        long[] sorted = Arrays.copyOf(micros, (int) Math.min(seen, micros.length));
        Arrays.sort(sorted);
        return new Frame(new ArrayList<>(recent), seen, refused, refusedDirhams, blind, perSecond, at(sorted, .5), at(sorted, .99), demo.score());
    }

    private static double at(long[] sorted, double share) {
        return sorted.length == 0 ? 0 : sorted[(int) (share * (sorted.length - 1))] / 1000.0;
    }
}
