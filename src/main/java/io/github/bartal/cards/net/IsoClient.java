package io.github.bartal.cards.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** The other side of the line: sends many payments on one connection and finds which answer belongs to which. */
public final class IsoClient implements AutoCloseable {
    private final Socket socket;
    private final DataOutputStream out;
    private final ReentrantLock writing = new ReentrantLock();
    private final Map<String, CompletableFuture<IsoMessage>> waiting = new ConcurrentHashMap<>();

    public IsoClient(String host, int port) throws IOException {
        socket = new Socket(host, port);
        socket.setTcpNoDelay(true);
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        Thread.ofVirtual().start(() -> listen(in));
    }

    public CompletableFuture<IsoMessage> send(IsoMessage message) {
        CompletableFuture<IsoMessage> answer = new CompletableFuture<>();
        waiting.put(key(message), answer);
        try {
            IsoServer.send(out, writing, message);
        } catch (IOException e) {
            answer.completeExceptionally(e);
        }
        return answer;
    }

    private static String key(IsoMessage message) {
        return message.get(IsoMessage.TERMINAL) + message.get(IsoMessage.TRACE);
    }

    private void listen(DataInputStream in) {
        IOException end;
        try {
            while (true) {
                IsoMessage answer = IsoMessage.fromBytes(in.readNBytes(in.readUnsignedShort()));
                CompletableFuture<IsoMessage> future = waiting.remove(key(answer));
                if (future != null) future.complete(answer);
            }
        } catch (IOException e) {
            end = e;
        }
        waiting.values().forEach(future -> future.completeExceptionally(end));
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
