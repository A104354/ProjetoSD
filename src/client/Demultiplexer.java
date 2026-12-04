package client;

import common.*;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public final class Demultiplexer implements AutoCloseable {
    private final TaggedConnection connection;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notificationReady = lock.newCondition();
    private final Map<Integer, Pending> pending = new HashMap<>();
    private final ArrayDeque<Frame> notifications = new ArrayDeque<>();
    private static final int MAX_NOTIFICATIONS = 256;
    private long nextId = 1;
    private IOException failure;
    private final Thread reader;

    private static final class Pending {
        final Condition ready;
        Frame response;
        Pending(Condition ready) { this.ready = ready; }
    }

    public Demultiplexer(TaggedConnection connection) {
        this.connection = connection;
        reader = new Thread(this::readLoop, "client-reader");
        reader.start();
    }

    public Frame request(int type, byte[] payload) throws IOException, InterruptedException {
        if (!Protocol.isRequest(type) || payload == null) throw new IllegalArgumentException("Pedido inválido");
        int id;
        Pending p;
        lock.lock();
        try {
            checkOpen();
            if (nextId > Integer.MAX_VALUE) throw new IOException("IDs esgotados; abrir nova sessão");
            id = (int) nextId++;
            p = new Pending(lock.newCondition());
            pending.put(id, p);
        } finally { lock.unlock(); }

        try {
            // Nunca manter o lock global durante operações de rede.
            try { connection.send(new Frame(id, type, payload)); }
            catch (IOException e) { fail(e); throw e; }
            lock.lock();
            try {
                while (p.response == null && failure == null) p.ready.await();
                if (p.response != null) return p.response;
                throw failure;
            } finally { lock.unlock(); }
        } finally {
            lock.lock();
            try { pending.remove(id); }
            finally { lock.unlock(); }
        }
    }

    public Frame takeNotification() throws IOException, InterruptedException {
        lock.lock();
        try {
            while (notifications.isEmpty() && failure == null) notificationReady.await();
            if (!notifications.isEmpty()) return notifications.removeFirst();
            throw failure;
        } finally { lock.unlock(); }
    }

    private void readLoop() {
        try {
            while (true) {
                Frame frame = connection.receive();
                lock.lock();
                try {
                    if (failure != null) return;
                    if (Protocol.isNotification(frame.type)) {
                        if (notifications.size() == MAX_NOTIFICATIONS)
                            throw new IOException("Fila de notificações cheia");
                        notifications.addLast(frame);
                        notificationReady.signal();
                    } else if (Protocol.isResponse(frame.type)) {
                        Pending p = pending.get(frame.requestId);
                        // Uma resposta tardia pode pertencer a uma thread interrompida.
                        if (p != null) {
                            if (p.response != null) throw new IOException("Resposta final duplicada");
                            p.response = frame;
                            p.ready.signal();
                        }
                    } else throw new IOException("Tipo de mensagem inesperado");
                } finally { lock.unlock(); }
            }
        } catch (IOException e) { fail(e); }
    }

    private void checkOpen() throws IOException { if (failure != null) throw failure; }

    private void fail(IOException error) {
        lock.lock();
        try {
            if (failure == null) failure = error;
            for (Pending p : pending.values()) p.ready.signal();
            notificationReady.signalAll();
        } finally { lock.unlock(); }
        try { connection.close(); } catch (IOException ignored) { }
    }

    public void close() { fail(new IOException("Conexão fechada")); }
}
