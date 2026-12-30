package client;

import common.TaggedConnection;
import common.TaggedConnection.Frame;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.locks.*;

/*
 * Várias threads partilham uma ligação: uma única thread lê as tramas e entrega cada uma
 * à thread que espera por essa tag (uma fila e uma condição por tag, como no guião 8).
 */
class Demultiplexer implements AutoCloseable {
	private class Entry {
		final Condition ready = l.newCondition();
		final Deque<byte[]> queue = new ArrayDeque<>();
		int waiters = 0;
	}

	private final TaggedConnection conn;
	private final Lock l = new ReentrantLock();
	private final Map<Integer, Entry> entries = new HashMap<>();
	private IOException failure;

	Demultiplexer(TaggedConnection conn) {
		this.conn = conn;
	}

	/* Chamar com o lock adquirido. */
	private Entry entry(int tag) {
		Entry e = entries.get(tag);
		if (e == null) {
			e = new Entry();
			entries.put(tag, e);
		}
		return e;
	}

	void start() {
		Thread reader = new Thread(() -> {
			try {
				while (true) {
					Frame f = conn.receive(); // bloqueia fora do lock
					l.lock();
					try {
						Entry e = entry(f.tag);
						e.queue.add(f.data);
						e.ready.signal();
					} finally {
						l.unlock();
					}
				}
			} catch (IOException ex) {
				l.lock();
				try {
					failure = ex;
					for (Entry e : entries.values())
						e.ready.signalAll(); // ninguém fica à espera para sempre
				} finally {
					l.unlock();
				}
			}
		});
		reader.setDaemon(true);
		reader.start();
	}

	void send(int tag, byte[] data) throws IOException {
		conn.send(tag, data);
	}

	byte[] receive(int tag) throws IOException, InterruptedException {
		l.lock();
		try {
			Entry e = entry(tag);
			e.waiters++;
			try {
				while (e.queue.isEmpty() && failure == null)
					e.ready.await();
			} finally {
				e.waiters--;
			}
			byte[] data = e.queue.poll();
			if (e.queue.isEmpty() && e.waiters == 0)
				entries.remove(tag);
			if (data == null)
				throw failure;
			return data;
		} finally {
			l.unlock();
		}
	}

	@Override
	public void close() throws IOException {
		conn.close();
	}
}
