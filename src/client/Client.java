package client;

import common.Protocol;
import common.TaggedConnection;
import java.io.*;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.locks.*;

/*
 * Biblioteca do cliente. Uma só ligação ao servidor, que pode ser usada por várias
 * threads ao mesmo tempo: cada pedido leva uma tag própria.
 */
public class Client implements AutoCloseable {
	private final Demultiplexer demux;
	private final Lock l = new ReentrantLock();
	private int nextTag = 0;

	public Client(String host, int port) throws IOException {
		demux = new Demultiplexer(new TaggedConnection(new Socket(host, port)));
		demux.start();
	}

	private int send(byte op, Protocol.Body body) throws IOException {
		int tag;
		l.lock();
		try {
			tag = ++nextTag;
		} finally {
			l.unlock();
		}
		demux.send(tag, Protocol.message(op, body));
		return tag;
	}

	private static DataInputStream open(byte[] data) {
		return new DataInputStream(new ByteArrayInputStream(data));
	}

	/* Envia um pedido e devolve o corpo da resposta OK; um ERROR vira exceção. */
	private DataInputStream request(byte op, Protocol.Body body)
			throws IOException, InterruptedException, ServiceException {
		DataInputStream in = open(demux.receive(send(op, body)));
		if (in.readByte() == Protocol.ERROR)
			throw new ServiceException(in.readUTF());
		return in;
	}

	public void register(String name, String password, String institution)
			throws IOException, InterruptedException, ServiceException {
		request(Protocol.REGISTER, o -> {
			o.writeUTF(name);
			o.writeUTF(password);
			o.writeUTF(institution);
		});
	}

	/* O administrador entra com o nome "admin". */
	public void login(String name, String password) throws IOException, InterruptedException, ServiceException {
		request(Protocol.LOGIN, o -> {
			o.writeUTF(name);
			o.writeUTF(password);
		});
	}

	/*
	 * Submete uma tarefa e espera pelo resultado. Enquanto espera, o listener (se não for
	 * null) é avisado quando a tarefa bloqueia e quando retoma.
	 */
	public List<String> submit(Graph graph, List<String> input, TaskListener listener)
			throws IOException, InterruptedException, ServiceException {
		int tag = send(Protocol.SUBMIT, o -> {
			graph.write(o);
			Protocol.writeList(o, input);
		});
		while (true) {
			DataInputStream in = open(demux.receive(tag));
			switch (in.readByte()) {
				case Protocol.BLOCKED -> {
					if (listener != null)
						listener.blocked();
				}
				case Protocol.RESUMED -> {
					if (listener != null)
						listener.resumed();
				}
				case Protocol.RESULT -> {
					return Protocol.readList(in);
				}
				default -> throw new ServiceException(in.readUTF());
			}
		}
	}

	public List<String> status() throws IOException, InterruptedException, ServiceException {
		return Protocol.readList(request(Protocol.STATUS, o -> {
		}));
	}

	// ---- administrador ----

	public int addAgent(String type, String host, int port, int capacity)
			throws IOException, InterruptedException, ServiceException {
		return request(Protocol.ADD_AGENT, o -> {
			o.writeUTF(type);
			o.writeUTF(host);
			o.writeInt(port);
			o.writeInt(capacity);
		}).readInt();
	}

	public List<Integer> addRelay(String host, int port)
			throws IOException, InterruptedException, ServiceException {
		DataInputStream in = request(Protocol.ADD_RELAY, o -> {
			o.writeUTF(host);
			o.writeInt(port);
		});
		List<Integer> ids = new ArrayList<>();
		for (int n = in.readInt(); n > 0; n--)
			ids.add(in.readInt());
		return ids;
	}

	/* Só retorna depois de terminados os RPCs em curso nesse agente. */
	public void removeAgent(int id) throws IOException, InterruptedException, ServiceException {
		request(Protocol.REMOVE_AGENT, o -> o.writeInt(id));
	}

	public void newClientWindow(String name) throws IOException, InterruptedException, ServiceException {
		request(Protocol.NEW_WINDOW_USER, o -> o.writeUTF(name));
	}

	public void newInstitutionWindow(String name) throws IOException, InterruptedException, ServiceException {
		request(Protocol.NEW_WINDOW_INST, o -> o.writeUTF(name));
	}

	@Override
	public void close() throws IOException {
		demux.close();
	}
}
