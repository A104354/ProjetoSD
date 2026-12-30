package server;

import java.util.*;
import java.util.concurrent.locks.*;

/*
 * Utilizadores, instituições e janelas. O lock protege apenas os dois mapas e é de
 * leitura-escrita: os logins só leem e podem correr em paralelo; os registos escrevem.
 */
class TokenManager {
	private final int t, lc, li;
	private final ReadWriteLock rw = new ReentrantReadWriteLock();
	private final Map<String, User> users = new HashMap<>();
	private final Map<String, Institution> institutions = new HashMap<>();

	TokenManager(int t, int lc, int li) {
		if (t <= 0 || lc < 0 || li < 0)
			throw new IllegalArgumentException("Limites de tokens inválidos");
		this.t = t;
		this.lc = lc;
		this.li = li;
	}

	/* Devolve null se o nome já existir ou for o do administrador. */
	User register(String name, String password, String inst) {
		rw.writeLock().lock();
		try {
			if (name.equals("admin") || users.containsKey(name))
				return null;
			Institution i = institutions.get(inst);
			if (i == null) {
				i = new Institution(t, lc, li);
				institutions.put(inst, i);
			}
			User u = new User(name, password, i);
			users.put(name, u);
			return u;
		} finally {
			rw.writeLock().unlock();
		}
	}

	User login(String name, String password) {
		rw.readLock().lock();
		try {
			User u = users.get(name);
			return u != null && u.password.equals(password) ? u : null;
		} finally {
			rw.readLock().unlock();
		}
	}

	boolean newUserWindow(String name) {
		User u;
		rw.readLock().lock();
		try {
			u = users.get(name);
		} finally {
			rw.readLock().unlock();
		}
		if (u == null)
			return false;
		u.inst.newWindow(u);
		return true;
	}

	boolean newInstitutionWindow(String name) {
		Institution i;
		rw.readLock().lock();
		try {
			i = institutions.get(name);
		} finally {
			rw.readLock().unlock();
		}
		if (i == null)
			return false;
		i.newWindow(null);
		return true;
	}

	/* Estado para o administrador. */
	List<String> describe() {
		List<String> out = new ArrayList<>();
		rw.readLock().lock();
		try {
			for (Map.Entry<String, Institution> e : institutions.entrySet())
				out.add("instituição " + e.getKey() + ": " + e.getValue().total());
			for (User u : users.values())
				out.add("utilizador " + u.name + ": " + u.inst.usage(u));
		} finally {
			rw.readLock().unlock();
		}
		return out;
	}
}
