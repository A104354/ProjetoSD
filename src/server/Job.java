package server;

import common.Protocol;
import java.io.*;
import java.util.*;
import java.util.concurrent.locks.*;

class Job {
	class Stage {
		final String id, type;
		private final List<String> depIds;
		private final List<Stage> deps = new ArrayList<>();
		private final List<Stage> succs = new ArrayList<>();
		private int missing;
		private List<String> output;
		int attempts = 0;
		private boolean paid = false; // tokens já consumidos

		private Stage(String id, String type, List<String> depIds) {
			this.id = id;
			this.type = type;
			this.depIds = depIds;
		}

		Job job() {
			return Job.this;
		}

		List<String> input() {
			l.lock();
			try {
				if (deps.isEmpty())
					return jobInput;
				List<String> in = new ArrayList<>();
				for (Stage d : deps)
					in.addAll(d.output);
				return in;
			} finally {
				l.unlock();
			}
		}

		void dispatch() {
			if (!isDone() && !agents.submit(this))
				fail("Sem agentes do tipo " + type);
		}
	}

	final int id;
	final User owner;
	private final Session session;
	private final int tag;
	private final AgentManager agents;
	private final Lock l = new ReentrantLock();
	private final Map<String, Stage> stages = new LinkedHashMap<>();
	private List<String> jobInput;
	private Stage first, last;
	private int completed = 0, blockedStages = 0;
	private boolean done = false;

	Job(int id, Session session, User owner, int tag, AgentManager agents) {
		this.id = id;
		this.session = session;
		this.owner = owner;
		this.tag = tag;
		this.agents = agents;
	}

	/* Lê e valida o grafo. Devolve null se for válido, senão o erro. */
	String parse(DataInputStream in) throws IOException {
		int n = in.readInt();
		if (n <= 0)
			return "Grafo vazio";
		for (int i = 0; i < n; i++) {
			Stage s = new Stage(in.readUTF(), in.readUTF(), Protocol.readList(in));
			if (stages.put(s.id, s) != null)
				return "Identificador repetido: " + s.id;
		}
		jobInput = Protocol.readList(in);

		Deque<Stage> order = new ArrayDeque<>();
		int sources = 0, sinks = 0;
		for (Stage s : stages.values()) {
			for (String d : s.depIds) {
				Stage dep = stages.get(d);
				if (dep == null)
					return "Dependência desconhecida: " + d;
				s.deps.add(dep);
				dep.succs.add(s);
			}
			s.missing = s.deps.size();
			if (s.missing == 0) {
				first = s;
				sources++;
				order.add(s);
			}
		}
		for (Stage s : stages.values()) {
			if (s.succs.isEmpty()) {
				last = s;
				sinks++;
			}
			if (!agents.hasType(s.type))
				return "Sem agentes registados do tipo " + s.type;
		}
		if (sources != 1 || sinks != 1)
			return "O grafo tem de ter uma única entrada e uma única saída";

		Map<Stage, Integer> degree = new HashMap<>();
		int visited = 0;
		while (!order.isEmpty()) {
			Stage s = order.poll();
			visited++;
			for (Stage next : s.succs) {
				int d = degree.getOrDefault(next, next.missing) - 1;
				degree.put(next, d);
				if (d == 0)
					order.add(next);
			}
		}
		return visited == n ? null : "O grafo tem ciclos";
	}

	void start() {
		owner.inst.request(first);
	}

	/*
	 * Etapas que um relé pode executar de seguida, a começar em head: prolonga-se enquanto a
	 * etapa atual tiver uma única sucessora, essa só depender dela, for de um tipo local ao
	 * relé e houver tokens. Os campos usados não mudam depois de parse(), exceto paid, que
	 * só é mexido pela thread que tem a etapa head.
	 */
	List<Stage> chain(Stage head, Set<String> localTypes) {
		List<Stage> chain = new ArrayList<>();
		chain.add(head);
		Stage s = head;
		while (s.succs.size() == 1) {
			Stage next = s.succs.get(0);
			if (next.deps.size() != 1 || !localTypes.contains(next.type)
					|| (!next.paid && !owner.inst.tryExtra(owner)))
				break;
			next.paid = true;
			chain.add(next);
			s = next;
		}
		return chain;
	}

	/* Fim de uma cadeia de etapas (normalmente só uma), com o output da última. */
	void complete(List<Stage> chain, List<String> output) {
		Stage s = chain.get(chain.size() - 1);
		List<Stage> ready = new ArrayList<>();
		l.lock();
		try {
			if (done)
				return;
			s.output = output;
			completed += chain.size();
			if (s == last) {
				finish(Protocol.message(Protocol.RESULT, o -> Protocol.writeList(o, output)));
				return;
			}
			for (Stage next : s.succs)
				if (--next.missing == 0)
					ready.add(next);
		} finally {
			l.unlock();
		}
		for (Stage next : ready) {
			if (next.paid) // tokens já consumidos numa cadeia que falhou
				next.dispatch();
			else
				owner.inst.request(next);
		}
	}

	void fail(String reason) {
		l.lock();
		try {
			if (!done)
				finish(Protocol.message(Protocol.ERROR, o -> o.writeUTF(reason)));
		} finally {
			l.unlock();
		}
	}

	private void finish(byte[] reply) {
		done = true;
		session.out.send(tag, reply);
		session.forget(this);
	}

	void blocked() {
		l.lock();
		try {
			if (!done && blockedStages++ == 0)
				session.out.send(tag, Protocol.message(Protocol.BLOCKED, o -> o.writeInt(id)));
		} finally {
			l.unlock();
		}
	}

	void resumed() {
		l.lock();
		try {
			if (!done && --blockedStages == 0)
				session.out.send(tag, Protocol.message(Protocol.RESUMED, o -> o.writeInt(id)));
		} finally {
			l.unlock();
		}
	}

	boolean isDone() {
		l.lock();
		try {
			return done;
		} finally {
			l.unlock();
		}
	}

	void cancel() {
		l.lock();
		try {
			done = true;
		} finally {
			l.unlock();
		}
	}

	String describe() {
		l.lock();
		try {
			return "tarefa " + id + ": " + completed + "/" + stages.size() + " etapas"
					+ (blockedStages > 0 ? " (bloqueada por falta de tokens)" : "");
		} finally {
			l.unlock();
		}
	}
}
