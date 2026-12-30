package server;

import common.TaggedConnection;
import common.Frame;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.locks.*;

class Outbox implements Runnable {
	private static final long MAX_PENDING = 4 * 1024 * 1024;   // a partir daqui não se leem mais pedidos
	private static final long HARD_LIMIT = 32 * 1024 * 1024;   // a partir daqui o cliente é desligado

	private final TaggedConnection conn;
	private final Lock l = new ReentrantLock();
	private final Condition notEmpty = l.newCondition();
	private final Condition hasRoom = l.newCondition();
	private final Deque<Frame> queue = new ArrayDeque<>();
	private long pending = 0;
	private boolean closed = false;

	Outbox(TaggedConnection conn) {
		this.conn = conn;
	}

	/*
	 * Nunca bloqueia. Os resultados de tarefas já aceites continuam a chegar mesmo que o
	 * cliente não leia, por isso há um limite a partir do qual ele é desligado. Com a fila
	 * vazia aceita-se sempre, para um resultado grande poder ser entregue.
	 */
	void send(int tag, byte type, List<String> args) {
		Frame frame = new Frame(tag, type, args);
		boolean full;
		l.lock();
		try {
			if (closed)
				return;
			full = !queue.isEmpty() && pending + frame.size() > HARD_LIMIT;
			if (!full) {
				queue.add(frame);
				pending += frame.size();
				notEmpty.signal();
			}
		} finally {
			l.unlock();
		}
		if (full)
			close();
	}

	void awaitRoom() throws InterruptedException {
		l.lock();
		try {
			while (pending > MAX_PENDING && !closed)
				hasRoom.await();
		} finally {
			l.unlock();
		}
	}

	void close() {
		l.lock();
		try {
			closed = true;
			queue.clear();
			notEmpty.signal();
			hasRoom.signal();
		} finally {
			l.unlock();
		}
		try {
			conn.close();
		} catch (IOException ignored) {
		}
	}

	public void run() {
		try {
			while (true) {
				Frame f;
				l.lock();
				try {
					while (queue.isEmpty() && !closed)
						notEmpty.await();
					if (closed)
						return;
					f = queue.poll();
				} finally {
					l.unlock();
				}
				conn.send(f);
				l.lock();
				try {
					pending -= f.size();
					if (pending <= MAX_PENDING)
						hasRoom.signal();
				} finally {
					l.unlock();
				}
			}
		} catch (IOException | InterruptedException e) {
			close();
		}
	}
}
