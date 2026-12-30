package common;

import java.io.*;
import java.net.Socket;
import java.util.concurrent.locks.*;

/* Trama: [int tamanho][int tag][dados]. Igual à da aula 8. */
public class TaggedConnection implements AutoCloseable {
	public static class Frame {
		public final int tag;
		public final byte[] data;

		public Frame(int tag, byte[] data) {
			this.tag = tag;
			this.data = data;
		}
	}

	private static final int MAX_FRAME = 16 * 1024 * 1024;

	private final Socket socket;
	private final DataInputStream is;
	private final DataOutputStream os;
	private final Lock sndLock = new ReentrantLock();
	private final Lock rcvLock = new ReentrantLock();

	public TaggedConnection(Socket socket) throws IOException {
		this.socket = socket;
		is = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
		os = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
	}

	public void send(int tag, byte[] data) throws IOException {
		sndLock.lock();
		try {
			os.writeInt(4 + data.length);
			os.writeInt(tag);
			os.write(data);
			os.flush();
		} finally {
			sndLock.unlock();
		}
	}

	public Frame receive() throws IOException {
		rcvLock.lock();
		try {
			int size = is.readInt();
			if (size < 4 || size > MAX_FRAME)
				throw new IOException("Trama inválida");
			int tag = is.readInt();
			byte[] data = new byte[size - 4];
			is.readFully(data);
			return new Frame(tag, data);
		} finally {
			rcvLock.unlock();
		}
	}

	public void close() throws IOException {
		socket.close();
	}
}
