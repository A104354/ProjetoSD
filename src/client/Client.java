package client;

import common.Frame;
import common.Graph;
import common.Protocol;
import common.TaggedConnection;
import java.io.IOException;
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

	private int send(byte op, Graph graph, List<String> args) throws IOException {
		int tag;
		l.lock();
		try {
			tag = ++nextTag;
		} finally {
			l.unlock();
		}
		demux.send(new Frame(tag, op, graph, args));
		return tag;
	}

	/* Envia um pedido e devolve o conteúdo da resposta OK; um ERROR vira exceção. */
	private List<String> request(byte op, String... args)
			throws IOException, InterruptedException, ServiceException {
		Frame reply = demux.receive(send(op, null, List.of(args)));
		if (reply.type == Protocol.ERROR)
			throw new ServiceException(reply.args.get(0));
		return reply.args;
	}

	public void register(String name, String password, String institution)
			throws IOException, InterruptedException, ServiceException {
		request(Protocol.REGISTER, name, password, institution);
	}

	/* O administrador entra com o nome "admin". */
	public void login(String name, String password) throws IOException, InterruptedException, ServiceException {
		request(Protocol.LOGIN, name, password);
	}

	/*
	 * Submete uma tarefa e espera pelo resultado. Enquanto espera, o listener (se não for
	 * null) é avisado quando a tarefa bloqueia e quando retoma.
	 */
	public List<String> submit(Graph graph, List<String> input, TaskListener listener)
			throws IOException, InterruptedException, ServiceException {
		int tag = send(Protocol.SUBMIT, graph, input);
		while (true) {
			Frame f = demux.receive(tag);
			switch (f.type) {
				case Protocol.BLOCKED -> {
					if (listener != null)
						listener.blocked();
				}
				case Protocol.RESUMED -> {
					if (listener != null)
						listener.resumed();
				}
				case Protocol.RESULT -> {
					return f.args;
				}
				default -> throw new ServiceException(f.args.get(0));
			}
		}
	}

	public List<String> status() throws IOException, InterruptedException, ServiceException {
		return request(Protocol.STATUS);
	}

	// ---- administrador ----

	public int addAgent(String type, String host, int port, int capacity)
			throws IOException, InterruptedException, ServiceException {
		return Integer.parseInt(request(Protocol.ADD_AGENT, type, host, String.valueOf(port),
				String.valueOf(capacity)).get(0));
	}

	public List<Integer> addRelay(String host, int port)
			throws IOException, InterruptedException, ServiceException {
		List<Integer> ids = new ArrayList<>();
		for (String id : request(Protocol.ADD_RELAY, host, String.valueOf(port)))
			ids.add(Integer.parseInt(id));
		return ids;
	}

	/* Só retorna depois de terminados os RPCs em curso nesse agente. */
	public void removeAgent(int id) throws IOException, InterruptedException, ServiceException {
		request(Protocol.REMOVE_AGENT, String.valueOf(id));
	}

	public void newClientWindow(String name) throws IOException, InterruptedException, ServiceException {
		request(Protocol.NEW_WINDOW_USER, name);
	}

	public void newInstitutionWindow(String name) throws IOException, InterruptedException, ServiceException {
		request(Protocol.NEW_WINDOW_INST, name);
	}

	@Override
	public void close() throws IOException {
		demux.close();
	}
}
