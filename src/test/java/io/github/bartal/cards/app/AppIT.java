package io.github.bartal.cards.app;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bartal.cards.net.IsoClient;
import io.github.bartal.cards.net.IsoMessage;
import io.github.bartal.cards.net.IsoServer;
import io.github.bartal.cards.risk.Decision;
import io.github.bartal.cards.risk.LocalMemory;
import io.github.bartal.cards.risk.Memory;
import io.github.bartal.cards.risk.Payment;
import io.github.bartal.cards.world.CardNumbers;
import io.github.bartal.cards.world.Terminal;
import io.github.bartal.cards.world.World;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/** The whole application, with a real Redis and a real Kafka. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"cards.port=0", "cards.secret=a-secret-for-the-tests", "cards.redis-timeout-millis=1000"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AppIT {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.0");

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("cards.redis", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    IsoServer server;
    @Autowired
    RedisMemory redis;
    @Autowired
    CardNumbers numbers;
    @Autowired
    ObjectMapper json;

    private static final long DAY = 86_400_000L, TODAY = System.currentTimeMillis() / DAY * DAY;

    @Test
    @Order(1)
    void redisRemembersExactlyLikeTheTrainingMemory() {
        World world = new World(150, 9, .03, numbers);
        LocalMemory local = new LocalMemory(false);
        int n = 0;
        for (int day = -8; day < 0; day++) {
            for (World.Event event : world.day(TODAY + day * DAY)) {
                double[] a = seen(redis, "same" + n++, event.payment()), b = seen(local, "", event.payment());
                assertArrayEquals(b, a, "payment " + n);
            }
        }
        assertTrue(n > 500);
    }

    private static double[] seen(Memory memory, String id, Payment payment) {
        AtomicReference<double[]> features = new AtomicReference<>();
        memory.decide(id, payment, before -> {
            features.set(io.github.bartal.cards.risk.Features.of(payment, before.card(), before.shop()));
            return Decision.of(Decision.Answer.APPROVED);
        });
        return features.get();
    }

    @Test
    @Order(2)
    void paymentsOfOneCardAtTheSameTimeAreAllCounted() throws InterruptedException {
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            String id = "together" + i;
            threads.add(Thread.startVirtualThread(() -> seen(redis, id, busy())));
        }
        for (Thread thread : threads) thread.join();
        assertEquals(20, seen(redis, "after", busy())[2], "payments in the last ten minutes");
    }

    private static Payment busy() {
        return new Payment(TODAY, "busy-card", 5_000, "busy-shop", 5411, 504, Payment.Entry.CHIP);
    }

    @Test
    @Order(3)
    void aPaymentGoesFromTheSocketToKafkaWithoutItsCardNumber() throws Exception {
        World.Event event = new World(10, 1, 0, numbers).day(TODAY).getFirst();
        Properties settings = new Properties();
        settings.put("bootstrap.servers", KAFKA.getBootstrapServers());
        settings.put("group.id", "test");
        settings.put("auto.offset.reset", "earliest");
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(settings, new StringDeserializer(), new StringDeserializer());
             IsoClient client = new IsoClient("localhost", server.port())) {
            consumer.subscribe(List.of(App.DECISIONS));
            IsoMessage question = new Terminal().write(event);
            assertEquals("00", client.send(question).get(5, TimeUnit.SECONDS).get(IsoMessage.ANSWER));
            assertEquals("00", client.send(question).get(5, TimeUnit.SECONDS).get(IsoMessage.ANSWER));
            List<String> values = new ArrayList<>();
            long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < end && values.isEmpty()) for (ConsumerRecord<String, String> found : consumer.poll(Duration.ofMillis(500))) values.add(found.value());
            for (ConsumerRecord<String, String> found : consumer.poll(Duration.ofSeconds(1))) values.add(found.value());
            assertEquals(1, values.size(), "the same message twice is one payment");
            assertFalse(values.getFirst().contains(event.number()));
            assertEquals(event.payment().dirhams(), json.readTree(values.getFirst()).get("dirhams").asDouble());
        }
    }

    @Test
    @Order(4)
    void shopsStillGetAnAnswerWhenRedisStops() throws Exception {
        World.Event event = new World(10, 2, 0, numbers).day(TODAY).getFirst();
        REDIS.stop();
        try (IsoClient client = new IsoClient("localhost", server.port())) {
            String answer = client.send(new Terminal().write(event)).get(5, TimeUnit.SECONDS).get(IsoMessage.ANSWER);
            assertTrue(answer.equals("00") || answer.equals("91"), answer);
        }
    }
}
