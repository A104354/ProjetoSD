package server;

import common.TaggedConnection;
import common.TaggedConnection.Frame;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.locks.*;

class Outbox implements Runnable {
	private static final long MAX_PENDING = 4 * 1024 * 1024;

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

	void send(int tag, byte[] data) {
		l.lock();
		try {
			if (closed)
				return;
			queue.add(new Frame(tag, data));
			pending += data.length;
			notEmpty.signal();
		} finally {
			l.unlock();
		}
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
				conn.send(f.tag, f.data);
				l.lock();
				try {
					pending -= f.data.length;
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
