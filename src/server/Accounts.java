package server;

import java.util.*;
import java.util.concurrent.locks.*;


class Accounts {
	static class User {
		final String name, password;
		final Institution inst;
		int used = 0;

		User(String name, String password, Institution inst) {
			this.name = name;
			this.password = password;
			this.inst = inst;
		}
	}

	class Institution {
		private final Lock l = new ReentrantLock();
		private int used = 0;
		private List<Job.Stage> blocked = new ArrayList<>();

		private boolean tryConsume(User u) {
			if ((long) u.used + t > lc || (long) used + t > li)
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

		void request(Job.Stage s) {
			l.lock();
			try {
				if (!s.isPaid() && !tryConsume(s.job().owner)) { // paga: veio de uma cadeia repetida
					blocked.add(s);
					s.job().blocked();
					return;
				}
			} finally {
				l.unlock();
			}
			s.dispatch();
		}

		private void newWindow(User u) {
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
						continue;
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

		private int used() {
			l.lock();
			try {
				return used;
			} finally {
				l.unlock();
			}
		}
	}

	private final int t, lc, li;
	private final Lock l = new ReentrantLock();
	private final Map<String, User> users = new HashMap<>();
	private final Map<String, Institution> institutions = new HashMap<>();

	Accounts(int t, int lc, int li) {
		this.t = t;
		this.lc = lc;
		this.li = li;
	}

	User register(String name, String password, String inst) {
		l.lock();
		try {
			if (name.equals("admin") || users.containsKey(name))
				return null;
			Institution i = institutions.get(inst);
			if (i == null) {
				i = new Institution();
				institutions.put(inst, i);
			}
			User u = new User(name, password, i);
			users.put(name, u);
			return u;
		} finally {
			l.unlock();
		}
	}

	User login(String name, String password) {
		l.lock();
		try {
			User u = users.get(name);
			return u != null && u.password.equals(password) ? u : null;
		} finally {
			l.unlock();
		}
	}

	boolean newUserWindow(String name) {
		User u;
		l.lock();
		try {
			u = users.get(name);
		} finally {
			l.unlock();
		}
		if (u == null)
			return false;
		u.inst.newWindow(u);
		return true;
	}

	boolean newInstitutionWindow(String name) {
		Institution i;
		l.lock();
		try {
			i = institutions.get(name);
		} finally {
			l.unlock();
		}
		if (i == null)
			return false;
		i.newWindow(null);
		return true;
	}

	List<String> describe() {
		List<String> out = new ArrayList<>();
		l.lock();
		try {
			for (Map.Entry<String, Institution> e : institutions.entrySet())
				out.add("instituição " + e.getKey() + ": " + e.getValue().used() + "/" + li + " tokens");
			for (User u : users.values())
				out.add("utilizador " + u.name + ": " + u.inst.usage(u));
		} finally {
			l.unlock();
		}
		return out;
	}
}
