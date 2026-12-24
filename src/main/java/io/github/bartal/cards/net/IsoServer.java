package io.github.bartal.cards.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.UnaryOperator;

/**
 * Listens for messages on a plain socket. Two bytes give the length, then comes the message.
 * One connection carries many payments at once, so each one gets its own virtual thread and answers can come back in another order.
 */
public final class IsoServer implements AutoCloseable {
    private static final int LONGEST = 1024, IDLE_MILLIS = 120_000, WAITING = 4096;
    private final ServerSocket server;
    private final UnaryOperator<IsoMessage> handler;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final Semaphore room = new Semaphore(WAITING); // when too many payments wait, stop reading: the network slows the senders down

    public IsoServer(int port, UnaryOperator<IsoMessage> handler) throws IOException {
        this.handler = handler;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(port), 256);
        Thread.ofPlatform().name("iso-server").start(this::accept);
    }

    public int port() {
        return server.getLocalPort();
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                open.add(socket);
                Thread.ofVirtual().start(() -> serve(socket));
            } catch (IOException e) {
                if (server.isClosed()) return;
            }
        }
    }

    private void serve(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(IDLE_MILLIS);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            ReentrantLock writing = new ReentrantLock();
            while (true) {
                int length = in.readUnsignedShort();
                if (length > LONGEST) return; // not our protocol
                byte[] bytes = in.readNBytes(length);
                if (bytes.length < length) return;
                IsoMessage question = IsoMessage.fromBytes(bytes); // unreadable: we cannot even answer, so hang up
                room.acquire();
                Thread.ofVirtual().start(() -> {
                    try {
                        send(out, writing, handler.apply(question));
                    } catch (IOException e) {
                        // the shop is gone; if it asks again, it gets the same answer
                    } finally {
                        room.release();
                    }
                });
            }
        } catch (EOFException | InterruptedException | IsoMessage.BadMessage e) {
            // end of the conversation
        } catch (IOException e) {
            // broken or silent connection
        } finally {
            open.remove(socket);
        }
    }

    static void send(DataOutputStream out, ReentrantLock writing, IsoMessage message) throws IOException {
        byte[] bytes = message.toBytes();
        writing.lock();
        try {
            out.writeShort(bytes.length);
            out.write(bytes);
            out.flush();
        } finally {
            writing.unlock();
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket socket : open) socket.close();
    }
}
