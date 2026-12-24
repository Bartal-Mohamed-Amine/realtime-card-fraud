package io.github.bartal.cards.app;

import io.github.bartal.cards.net.IsoServer;
import io.github.bartal.cards.net.Switch;
import io.github.bartal.cards.risk.Judge;
import io.github.bartal.cards.risk.Model;
import io.github.bartal.cards.world.CardNumbers;
import java.io.IOException;
import java.time.Clock;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(App.Settings.class)
public class App {
    static final String DECISIONS = "decisions";

    @ConfigurationProperties("cards")
    record Settings(int port, String secret, String redis, int redisTimeoutMillis, boolean demo, int demoPerSecond) {
    }

    public static void main(String[] args) {
        SpringApplication.run(App.class, args);
    }

    @Bean
    CardNumbers cardNumbers(Settings settings) {
        return new CardNumbers(settings.secret());
    }

    @Bean
    RedisMemory memory(Settings settings) {
        return new RedisMemory(settings.redis(), settings.redisTimeoutMillis());
    }

    @Bean
    Switch paymentSwitch(RedisMemory memory, CardNumbers numbers, Journal journal) {
        return new Switch(memory, new Judge(Model.load()), numbers, Clock.systemUTC(), journal::add);
    }

    @Bean
    IsoServer isoServer(Settings settings, Switch paymentSwitch) throws IOException {
        return new IsoServer(settings.port(), paymentSwitch::handle);
    }

    @Bean
    NewTopic decisions() {
        return TopicBuilder.name(DECISIONS).partitions(3).replicas(1).build();
    }
}
