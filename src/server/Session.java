package server;

import common.Protocol;
import common.TaggedConnection;
import common.Frame;
import java.io.IOException;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.locks.*;

class Session implements Runnable {
	private static final Lock idLock = new ReentrantLock();
	private static int nextJobId = 1;

	private final TaggedConnection conn;
	private final TokenManager accounts;
	private final AgentManager agents;
	private final String adminPassword;
	final Outbox out;

	private final Lock l = new ReentrantLock();
	private final Set<Job> jobs = new LinkedHashSet<>();
	private User user;
	private boolean admin = false;

	Session(Socket s, TokenManager accounts, AgentManager agents, String adminPassword) throws IOException {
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
				try {
					handle(f);
				} catch (RuntimeException e) { // faltam argumentos ou um número é inválido
					error(f.tag, "Pedido mal formado");
				}
			}
		} catch (IOException | InterruptedException ignored) {
			// cliente desligou-se ou violou o protocolo
		} finally {
			for (Job j : jobs())
				j.cancel();
			if (user != null)
				user.inst.discardCancelled();
			out.close();
		}
	}

	private void handle(Frame f) {
		int tag = f.tag;
		byte op = f.type;
		if (op == Protocol.REGISTER || op == Protocol.LOGIN) {
			authenticate(tag, op, f.args);
			return;
		}
		if (user == null && !admin) {
			error(tag, "Não autenticado");
			return;
		}
		if (op == Protocol.STATUS)
			status(tag);
		else if (op == Protocol.SUBMIT && user != null)
			submit(f);
		else if (op >= Protocol.ADD_AGENT && op <= Protocol.ADD_RELAY && admin)
			administer(tag, op, f.args);
		else
			error(tag, "Operação não permitida");
	}

	private void authenticate(int tag, byte op, List<String> args) {
		String name = args.get(0), password = args.get(1);
		String inst = op == Protocol.REGISTER ? args.get(2) : null;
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

	private void submit(Frame f) {
		int id;
		idLock.lock();
		try {
			id = nextJobId++;
		} finally {
			idLock.unlock();
		}
		Job job = new Job(id, this, user, f.tag, agents);
		String problem = job.build(f.graph, f.args);
		if (problem != null) {
			error(f.tag, problem);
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

	private void administer(int tag, byte op, List<String> args) {
		if (op == Protocol.ADD_AGENT) {
			String type = args.get(0), host = args.get(1);
			int port = Integer.parseInt(args.get(2)), max = Integer.parseInt(args.get(3));
			// ligar pode demorar: não prende os outros pedidos desta ligação
			new Thread(() -> {
				try {
					ok(tag, List.of(String.valueOf(agents.add(type, host, port, max))));
				} catch (IOException | RuntimeException e) {
					error(tag, e.getMessage());
				}
			}).start();
		} else if (op == Protocol.ADD_RELAY) {
			String host = args.get(0);
			int port = Integer.parseInt(args.get(1));
			new Thread(() -> {
				try {
					List<String> ids = new ArrayList<>();
					for (int id : agents.addRelay(host, port))
						ids.add(String.valueOf(id));
					ok(tag, ids);
				} catch (IOException | RuntimeException e) {
					error(tag, "Não foi possível registar o relé: " + e.getMessage());
				}
			}).start();
		} else if (op == Protocol.REMOVE_AGENT) {
			if (!agents.remove(Integer.parseInt(args.get(0)), () -> ok(tag, List.of())))
				error(tag, "Agente desconhecido");
		} else if (op == Protocol.NEW_WINDOW_USER) {
			reply(tag, accounts.newUserWindow(args.get(0)), "Utilizador desconhecido");
		} else {
			reply(tag, accounts.newInstitutionWindow(args.get(0)), "Instituição desconhecida");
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
		ok(tag, lines);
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

	private void reply(int tag, boolean success, String reason) {
		if (success)
			ok(tag, List.of());
		else
			error(tag, reason);
	}

	private void ok(int tag, List<String> values) {
		out.send(tag, Protocol.OK, values);
	}

	private void error(int tag, String reason) {
		out.send(tag, Protocol.ERROR, List.of(String.valueOf(reason)));
	}
}
