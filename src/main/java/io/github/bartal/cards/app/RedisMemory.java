package io.github.bartal.cards.app;

import io.github.bartal.cards.risk.CardHistory;
import io.github.bartal.cards.risk.Decision;
import io.github.bartal.cards.risk.Memory;
import io.github.bartal.cards.risk.Payment;
import io.github.bartal.cards.risk.ShopActivity;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.ByteArrayCodec;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Histories in Redis, shared by every copy of the application. Two trips for each payment: read everything, judge, write everything.
 * The write works only if the history is still the one that was read. If not, another payment of the same card came first: read and judge again.
 */
final class RedisMemory implements Memory, AutoCloseable {
    private static final int TRIES = 50;
    // Keys: the answer, the card, the shop now, the shop ten minutes ago
    private static final String READ = """
            local now = redis.call('HMGET', KEYS[3], 'all', 'tiny')
            local before = redis.call('HMGET', KEYS[4], 'all', 'tiny')
            return {redis.call('GET', KEYS[1]), redis.call('GET', KEYS[2]), now[1], now[2], before[1], before[2]}
            """;
    private static final String WRITE = """
            if redis.call('EXISTS', KEYS[1]) == 1 or (redis.call('GET', KEYS[2]) or '') ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[2], ARGV[2], 'EX', 7776000)
            redis.call('HINCRBY', KEYS[3], 'all', 1)
            redis.call('HINCRBY', KEYS[3], 'tiny', ARGV[4])
            redis.call('EXPIRE', KEYS[3], 1800)
            redis.call('SET', KEYS[1], ARGV[3], 'EX', 900)
            return 1
            """;
    private static final byte[] NOTHING = {}, ONE = {'1'}, ZERO = {'0'};

    private final RedisClient client;
    private final StatefulRedisConnection<byte[], byte[]> connection;
    private final String read, write;

    RedisMemory(String url, int timeoutMillis) {
        Duration timeout = Duration.ofMillis(timeoutMillis);
        client = RedisClient.create(RedisURI.create(url));
        client.setOptions(ClientOptions.builder().timeoutOptions(TimeoutOptions.enabled(timeout))
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).build()); // fail at once rather than queue
        connection = client.connect(ByteArrayCodec.INSTANCE);
        read = connection.sync().scriptLoad(READ.getBytes());
        write = connection.sync().scriptLoad(WRITE.getBytes());
    }

    @Override
    public Decision decide(String messageId, Payment p, Function<Before, Decision> judge) {
        long slice = p.time() / ShopActivity.SLICE;
        byte[][] keys = {key("answer", messageId), key("card", p.card()), key("shop", p.merchant() + ':' + slice), key("shop", p.merchant() + ':' + (slice - 1))};
        for (int i = 0; i < TRIES; i++) {
            List<byte[]> known = run(read, READ, ScriptOutputType.MULTI, keys);
            if (known.get(0) != null) return Decision.fromText(new String(known.get(0)));
            byte[] old = known.get(1) == null ? NOTHING : known.get(1);
            CardHistory history = old.length == 0 ? CardHistory.EMPTY : CardHistory.fromBytes(old);
            Decision decision = judge.apply(new Before(history, new ShopActivity(number(known.get(2)) + number(known.get(4)), number(known.get(3)) + number(known.get(5)))));
            Long written = run(write, WRITE, ScriptOutputType.INTEGER, keys, old, history.after(p).toBytes(), decision.toText().getBytes(), p.tiny() ? ONE : ZERO);
            if (written == 1) return decision;
        }
        throw new IllegalStateException("Too many payments of one card at the same time");
    }

    private <T> T run(String digest, String script, ScriptOutputType type, byte[][] keys, byte[]... values) {
        RedisCommands<byte[], byte[]> redis = connection.sync();
        try {
            return redis.evalsha(digest, type, keys, values);
        } catch (RedisNoScriptException e) { // Redis was restarted and forgot the scripts
            return redis.eval(script.getBytes(), type, keys, values);
        }
    }

    @Override
    public Optional<Decision> answered(String messageId) {
        return Optional.ofNullable(connection.sync().get(key("answer", messageId))).map(text -> Decision.fromText(new String(text)));
    }

    private static byte[] key(String kind, String id) {
        return (kind + ':' + id).getBytes();
    }

    private static long number(byte[] text) {
        return text == null ? 0 : Long.parseLong(new String(text));
    }

    @Override
    public void close() {
        connection.close();
        client.shutdown();
    }
}
