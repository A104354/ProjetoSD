package server;

import java.util.*;
import java.util.concurrent.locks.*;

/*
 * Consumo de uma instituição e etapas bloqueadas. O lock protege o consumo da
 * instituição e o de todos os seus utilizadores, por isso os dois limites são
 * verificados e atualizados de forma atómica.
 */
class Institution {
	private final int t, lc, li;
	private final Lock l = new ReentrantLock();
	private int used = 0;
	private List<Job.Stage> blocked = new ArrayList<>();

	Institution(int t, int lc, int li) {
		this.t = t;
		this.lc = lc;
		this.li = li;
	}

	/* Chamar com o lock adquirido. */
	private boolean tryConsume(User u) {
		if (t > lc - u.used || t > li - used)
			return false;
		u.used += t;
		used += t;
		return true;
	}

	/* Tokens para mais uma etapa de uma cadeia: nunca bloqueia a etapa. */
	boolean tryExtra(User u) {
		l.lock();
		try {
			return tryConsume(u);
		} finally {
			l.unlock();
		}
	}

	/* Um cliente desligou-se: as etapas das tarefas canceladas não ficam à espera. */
	void discardCancelled() {
		l.lock();
		try {
			blocked.removeIf(s -> s.job().isDone());
		} finally {
			l.unlock();
		}
	}

	/* Envia a etapa para os agentes ou guarda-a até haver tokens. */
	void request(Job.Stage s) {
		l.lock();
		try {
			if (!tryConsume(s.job().owner)) {
				blocked.add(s);
				s.job().blocked(); // dentro do lock: nunca depois do resumed()
				return;
			}
		} finally {
			l.unlock();
		}
		s.dispatch();
	}

	/* Com u == null repõe a instituição; caso contrário repõe só esse utilizador. */
	void newWindow(User u) {
		List<Job.Stage> ready = new ArrayList<>();
		l.lock();
		try {
			if (u == null)
				used = 0;
			else
				u.used = 0;
			List<Job.Stage> still = new ArrayList<>();
			for (Job.Stage s : blocked) {
				if (s.job().isDone())
					continue; // tarefa cancelada ou falhada
				if (tryConsume(s.job().owner)) {
					ready.add(s);
					s.job().resumed();
				} else
					still.add(s);
			}
			blocked = still;
		} finally {
			l.unlock();
		}
		for (Job.Stage s : ready)
			s.dispatch();
	}

	String usage(User u) {
		l.lock();
		try {
			return "cliente " + u.used + "/" + lc + " tokens; instituição " + used + "/" + li;
		} finally {
			l.unlock();
		}
	}

	String total() {
		l.lock();
		try {
			return used + "/" + li + " tokens";
		} finally {
			l.unlock();
		}
	}
}
