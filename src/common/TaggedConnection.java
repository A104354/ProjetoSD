package common;

import java.io.*;
import java.net.Socket;
import java.util.concurrent.locks.*;

/*
 * Ligação que troca mensagens: [int tag][byte tipo][grafo, só num SUBMIT][lista de Strings].
 * Os campos são escritos e lidos diretamente no stream (como no guião 7). Um lock para
 * enviar e outro para receber, para uma thread poder ler enquanto outra escreve.
 */
public class TaggedConnection implements AutoCloseable {
	private static final int BUFFER = 64 * 1024;

	private final Socket socket;
	private final DataInputStream is;
	private final DataOutputStream os;
	private final Lock sndLock = new ReentrantLock();
	private final Lock rcvLock = new ReentrantLock();

	public TaggedConnection(Socket socket) throws IOException {
		this.socket = socket;
		is = new DataInputStream(new BufferedInputStream(socket.getInputStream(), BUFFER));
		os = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), BUFFER));
	}

	/*
	 * Uma mensagem inválida é recusada antes de se escrever o primeiro byte, e a ligação
	 * continua utilizável. Se a escrita falhar a meio, a ligação é fechada.
	 */
	public void send(Frame f) throws IOException {
		if (f.type == Protocol.SUBMIT)
			f.graph.check();
		Protocol.check(f.args);
		sndLock.lock();
		try {
			os.writeInt(f.tag);
			os.writeByte(f.type);
			if (f.type == Protocol.SUBMIT)
				f.graph.write(os);
			Protocol.writeList(os, f.args);
			os.flush();
		} catch (IOException e) {
			socket.close();
			throw e;
		} finally {
			sndLock.unlock();
		}
	}

	public Frame receive() throws IOException {
		rcvLock.lock();
		try {
			int tag = is.readInt();
			byte type = is.readByte();
				Graph graph = type == Protocol.SUBMIT ? Graph.read(is) : null;
			return new Frame(tag, type, graph, Protocol.readList(is));
		} finally {
			rcvLock.unlock();
		}
	}

	public void close() throws IOException {
		socket.close();
	}
}
