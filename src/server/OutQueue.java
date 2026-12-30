package server;

import common.Frame;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Fila de frames à espera de serem escritos no socket de um cliente.
 * Qualquer thread pode pôr frames; só a thread escritora desse cliente os tira.
 * Tem um limite de tamanho (aproximado, em caracteres): um cliente que não lê as respostas não faz o servidor
 * acumular memória sem fim.
 */
public class OutQueue {
    private final Lock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();
    private final Deque<Frame> queue = new ArrayDeque<>();
    private final long maxBytes;
    private long bytes = 0;
    private boolean closed = false;

    public OutQueue(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    public boolean put(Frame frame) {
        lock.lock();
        try {
            if (closed || (!queue.isEmpty() && bytes + frame.size() > maxBytes))
                return false;
            queue.add(frame);
            bytes += frame.size();
            notEmpty.signal();
            return true;
        } finally {
            lock.unlock();
        }
    }

    public Frame take() throws InterruptedException {
        lock.lock();
        try {
            while (queue.isEmpty() && !closed)
                notEmpty.await();
            if (closed)
                return null;
            Frame frame = queue.poll();
            bytes -= frame.size();
            return frame;
        } finally {
            lock.unlock();
        }
    }

    public void close() {
        lock.lock();
        try {
            closed = true;
            queue.clear();
            notEmpty.signalAll();
        } finally {
            lock.unlock();
        }
    }
}
