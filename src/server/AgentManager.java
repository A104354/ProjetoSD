package server;

import common.Protocol;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.locks.*;

class AgentManager {
	private static class Pool {
		final Lock l = new ReentrantLock();
		final Deque<Job.Stage> ready = new ArrayDeque<>();
		final Deque<Worker> idle = new ArrayDeque<>();
		int agents = 0;
	}

	private static class Agent {
		int id, max, port, live, busy;
		String type, host;
		Pool pool;
		boolean removing = false;
		Set<String> localTypes; // só nos agentes alcançados por um relé; senão null
		final List<Worker> workers = new ArrayList<>();
		final List<Runnable> onRemoved = new ArrayList<>();
	}

	private static class Link {
		final Socket socket;
		final DataInputStream in;
		final DataOutputStream out;

		Link(String host, int port) throws IOException {
			socket = new Socket(host, port);
			in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
			out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
		}

		List<String> call(List<String> input) throws IOException {
			Protocol.writeList(out, input);
			out.flush();
			return Protocol.readList(in);
		}

		void close() {
			try {
				socket.close();
			} catch (IOException ignored) {
			}
		}
	}

	private final Lock l = new ReentrantLock();
	private final Map<String, Pool> pools = new HashMap<>();
	private final Map<Integer, Agent> registry = new TreeMap<>();
	private int nextId = 1;

	private Pool pool(String type) {
		l.lock();
		try {
			Pool p = pools.get(type);
			if (p == null) {
				p = new Pool();
				pools.put(type, p);
			}
			return p;
		} finally {
			l.unlock();
		}
	}

	/*
	 * Regista os agentes de uma máquina com relé: pergunta ao relé que tipos tem (um pedido
	 * com a lista de tipos vazia) e regista um agente por tipo, com as ligações ao relé.
	 */
	List<Integer> addRelay(String host, int port) throws IOException {
		List<String> specs;
		Link k = new Link(host, port);
		try {
			Protocol.writeList(k.out, List.of());
			specs = k.call(List.of());
		} finally {
			k.close();
		}
		Set<String> local = new HashSet<>();
		for (int i = 0; i < specs.size(); i += 2)
			local.add(specs.get(i));
		List<Integer> ids = new ArrayList<>();
		for (int i = 0; i < specs.size(); i += 2)
			ids.add(add(specs.get(i), host, port, Integer.parseInt(specs.get(i + 1)), local));
		return ids;
	}

	int add(String type, String host, int port, int max) throws IOException {
		return add(type, host, port, max, null);
	}

	private int add(String type, String host, int port, int max, Set<String> localTypes) throws IOException {
		if (max < 1 || max > 1000)
			throw new IOException("Número de etapas concorrentes inválido");
		List<Link> links = new ArrayList<>();
		try {
			for (int i = 0; i < max; i++)
				links.add(new Link(host, port));
		} catch (IOException | IllegalArgumentException e) {
			for (Link k : links)
				k.close();
			throw new IOException("Não foi possível ligar ao agente: " + e.getMessage());
		}

		Agent a = new Agent();
		a.type = type;
		a.host = host;
		a.port = port;
		a.max = a.live = max;
		a.localTypes = localTypes;
		a.pool = pool(type);
		a.pool.l.lock();
		try {
			l.lock();
			try {
				a.id = nextId++;
				registry.put(a.id, a);
			} finally {
				l.unlock();
			}
			a.pool.agents++;
			for (Link k : links) {
				Worker w = new Worker(a, k);
				a.workers.add(w);
				new Thread(w).start();
			}
		} finally {
			a.pool.l.unlock();
		}
		return a.id;
	}

	boolean remove(int id, Runnable onRemoved) {
		Agent a;
		l.lock();
		try {
			a = registry.get(id);
		} finally {
			l.unlock();
		}
		if (a == null)
			return false;
		List<Job.Stage> orphans = new ArrayList<>();
		a.pool.l.lock();
		try {
			if (a.live == 0)
				return false;
			a.onRemoved.add(onRemoved);
			if (!a.removing) {
				a.removing = true;
				if (--a.pool.agents == 0) {
					orphans.addAll(a.pool.ready);
					a.pool.ready.clear();
				}
				for (Worker w : a.workers)
					w.wake.signal();
			}
		} finally {
			a.pool.l.unlock();
		}
		for (Job.Stage s : orphans)
			s.job().fail("Sem agentes do tipo " + s.type);
		return true;
	}

	boolean hasType(String type) {
		Pool p = pool(type);
		p.l.lock();
		try {
			return p.agents > 0;
		} finally {
			p.l.unlock();
		}
	}

	boolean submit(Job.Stage s) {
		Pool p = pool(s.type);
		p.l.lock();
		try {
			if (p.agents == 0)
				return false;
			Worker w = p.idle.pollFirst();
			if (w == null)
				p.ready.add(s);
			else {
				w.assigned = s;
				w.wake.signal();
			}
			return true;
		} finally {
			p.l.unlock();
		}
	}

	List<String> describe() {
		List<Agent> list;
		l.lock();
		try {
			list = new ArrayList<>(registry.values());
		} finally {
			l.unlock();
		}
		List<String> out = new ArrayList<>();
		for (Agent a : list) {
			a.pool.l.lock();
			try {
				out.add("agente " + a.id + " [" + a.type + "] " + a.host + ":" + a.port + " ocupado " + a.busy + "/"
						+ a.max + (a.removing ? " (em remoção)" : "") + ", em fila no tipo: " + a.pool.ready.size());
			} finally {
				a.pool.l.unlock();
			}
		}
		return out;
	}

	private class Worker implements Runnable {
		final Agent agent;
		final Condition wake;
		Job.Stage assigned;
		private Link link;

		Worker(Agent agent, Link link) {
			this.agent = agent;
			this.link = link;
			this.wake = agent.pool.l.newCondition();
		}

		private Job.Stage next() throws InterruptedException {
			Pool p = agent.pool;
			Job.Stage s = null;
			p.l.lock();
			try {
				if (!agent.removing) {
					s = p.ready.poll();
					if (s == null) {
						p.idle.addFirst(this);
						while (assigned == null && !agent.removing)
							wake.await();
						p.idle.remove(this);
						s = assigned;
						assigned = null;
					}
				}
				if (s != null && !agent.removing) {
					agent.busy++;
					return s;
				}
			} finally {
				p.l.unlock();
			}
			if (s != null)
				s.dispatch();
			return null;
		}

		public void run() {
			try {
				Job.Stage s;
				while ((s = next()) != null)
					execute(s);
			} catch (InterruptedException ignored) {
			} finally {
				exit();
			}
		}

		private void execute(Job.Stage s) {
			List<String> output = null;
			List<Job.Stage> chain = List.of(s);
			boolean failed = false;
			if (!s.job().isDone()) {
				try {
					if (agent.localTypes != null) { // relé: dizer-lhe que etapas executar de seguida
						chain = s.job().chain(s, agent.localTypes);
						List<String> types = new ArrayList<>();
						for (Job.Stage c : chain)
							types.add(c.type);
						Protocol.writeList(link.out, types);
					}
					output = link.call(s.input());
				} catch (IOException e) {
					failed = true;
				}
			}
			agent.pool.l.lock();
			try {
				agent.busy--;
			} finally {
				agent.pool.l.unlock();
			}
			if (output != null)
				s.job().complete(chain, output);
			if (failed)
				recover(s);
		}

		private void recover(Job.Stage s) {
			link.close();
			try {
				link = new Link(agent.host, agent.port);
				if (++s.attempts >= 3) {
					s.job().fail("A etapa " + s.id + " falhou repetidamente");
					return;
				}
			} catch (IOException e) {
				remove(agent.id, () -> {
				}); // agente inacessível
			}
			s.dispatch();
		}

		private void exit() {
			link.close();
			List<Runnable> callbacks = null;
			agent.pool.l.lock();
			try {
				if (--agent.live == 0)
					callbacks = new ArrayList<>(agent.onRemoved);
			} finally {
				agent.pool.l.unlock();
			}
			if (callbacks == null)
				return;
			l.lock();
			try {
				registry.remove(agent.id);
			} finally {
				l.unlock();
			}
			for (Runnable r : callbacks)
				r.run();
		}
	}
}
