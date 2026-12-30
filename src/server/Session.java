package server;

import common.Protocol;
import common.TaggedConnection;
import common.TaggedConnection.Frame;
import java.io.*;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.locks.*;

class Session implements Runnable {
	private static final Lock idLock = new ReentrantLock();
	private static int nextJobId = 1;

	private final TaggedConnection conn;
	private final Accounts accounts;
	private final AgentManager agents;
	private final String adminPassword;
	final Outbox out;

	private final Lock l = new ReentrantLock();
	private final Set<Job> jobs = new LinkedHashSet<>();
	private Accounts.User user;
	private boolean admin = false;

	Session(Socket s, Accounts accounts, AgentManager agents, String adminPassword) throws IOException {
		this.conn = new TaggedConnection(s);
		this.accounts = accounts;
		this.agents = agents;
		this.adminPassword = adminPassword;
		this.out = new Outbox(conn);
	}

	public void run() {
		new Thread(out).start();
		try {
			while (true) {
				out.awaitRoom();
				Frame f = conn.receive();
				handle(f.tag, new DataInputStream(new ByteArrayInputStream(f.data)));
			}
		} catch (IOException | InterruptedException ignored) {
			// cliente desligou-se ou violou o protocolo
		} finally {
			for (Job j : jobs())
				j.cancel();
			out.close();
		}
	}

	private void handle(int tag, DataInputStream in) throws IOException {
		byte op = in.readByte();
		boolean auth = op == Protocol.REGISTER || op == Protocol.LOGIN;
		if (auth) {
			authenticate(tag, op, in);
			return;
		}
		if (user == null && !admin) {
			error(tag, "Não autenticado");
			return;
		}
		if (op == Protocol.STATUS)
			status(tag);
		else if (op == Protocol.SUBMIT && user != null)
			submit(tag, in);
		else if (op >= Protocol.ADD_AGENT && op <= Protocol.ADD_RELAY && admin)
			administer(tag, op, in);
		else
			error(tag, "Operação não permitida");
	}

	private void authenticate(int tag, byte op, DataInputStream in) throws IOException {
		String name = in.readUTF(), password = in.readUTF();
		String inst = op == Protocol.REGISTER ? in.readUTF() : null;
		if (user != null || admin) {
			error(tag, "Ligação já autenticada");
		} else if (op == Protocol.REGISTER) {
			user = accounts.register(name, password, inst);
			reply(tag, user != null, "Nome já existe");
		} else if (name.equals("admin")) {
			admin = password.equals(adminPassword);
			reply(tag, admin, "Credenciais inválidas");
		} else {
			user = accounts.login(name, password);
			reply(tag, user != null, "Credenciais inválidas");
		}
	}

	private void submit(int tag, DataInputStream in) throws IOException {
		int id;
		idLock.lock();
		try {
			id = nextJobId++;
		} finally {
			idLock.unlock();
		}
		Job job = new Job(id, this, user, tag, agents);
		String problem = job.parse(in);
		if (problem != null) {
			error(tag, problem);
			return;
		}
		l.lock();
		try {
			jobs.add(job);
		} finally {
			l.unlock();
		}
		job.start();
	}

	private void administer(int tag, byte op, DataInputStream in) throws IOException {
		if (op == Protocol.ADD_AGENT) {
			String type = in.readUTF(), host = in.readUTF();
			int port = in.readInt(), max = in.readInt();
			new Thread(() -> {
				try {
					int id = agents.add(type, host, port, max);
					out.send(tag, Protocol.message(Protocol.OK, o -> o.writeInt(id)));
				} catch (IOException e) {
					error(tag, e.getMessage());
				}
			}).start();
		} else if (op == Protocol.ADD_RELAY) {
			String host = in.readUTF();
			int port = in.readInt();
			new Thread(() -> {
				try {
					List<Integer> ids = agents.addRelay(host, port);
					out.send(tag, Protocol.message(Protocol.OK, o -> {
						o.writeInt(ids.size());
						for (int id : ids)
							o.writeInt(id);
					}));
				} catch (IOException | RuntimeException e) {
					error(tag, "Não foi possível registar o relé: " + e.getMessage());
				}
			}).start();
		} else if (op == Protocol.REMOVE_AGENT) {
			if (!agents.remove(in.readInt(), () -> reply(tag, true, null)))
				error(tag, "Agente desconhecido");
		} else if (op == Protocol.NEW_WINDOW_USER) {
			reply(tag, accounts.newUserWindow(in.readUTF()), "Utilizador desconhecido");
		} else {
			reply(tag, accounts.newInstitutionWindow(in.readUTF()), "Instituição desconhecida");
		}
	}

	private void status(int tag) {
		List<String> lines = new ArrayList<>();
		if (admin) {
			lines.addAll(agents.describe());
			lines.addAll(accounts.describe());
		} else {
			lines.add(user.inst.usage(user));
			for (Job j : jobs())
				lines.add(j.describe());
		}
		out.send(tag, Protocol.message(Protocol.OK, o -> Protocol.writeList(o, lines)));
	}

	private List<Job> jobs() {
		l.lock();
		try {
			return new ArrayList<>(jobs);
		} finally {
			l.unlock();
		}
	}

	void forget(Job job) {
		l.lock();
		try {
			jobs.remove(job);
		} finally {
			l.unlock();
		}
	}

	private void reply(int tag, boolean ok, String reason) {
		if (ok)
			out.send(tag, Protocol.message(Protocol.OK, o -> {
			}));
		else
			error(tag, reason);
	}

	private void error(int tag, String reason) {
		out.send(tag, Protocol.message(Protocol.ERROR, o -> o.writeUTF(reason)));
	}
}
