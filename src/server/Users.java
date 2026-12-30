package server;

import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Utilizadores e instituições registados. Os logins só leem e são frequentes;
 * os registos escrevem e são raros. Por isso usa-se um lock de leitura-escrita.
 */
public class Users {
    public static final String ADMIN = "admin";

    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
    private final Map<String, User> users = new HashMap<>();
    private final Map<String, Institution> institutions = new HashMap<>();
    private final int stepCost, clientLimit, institutionLimit;

    public Users(String adminPassword, int stepCost, int clientLimit, int institutionLimit) {
        this.stepCost = stepCost;
        this.clientLimit = clientLimit;
        this.institutionLimit = institutionLimit;
        users.put(ADMIN, new User(ADMIN, adminPassword, null, true));
    }

    public User register(String name, String password, String institutionName) {
        rw.writeLock().lock();
        try {
            if (users.containsKey(name))
                return null;
            Institution institution = institutions.get(institutionName);
            if (institution == null) {
                institution = new Institution(institutionName, stepCost, clientLimit, institutionLimit);
                institutions.put(institutionName, institution);
            }
            User user = new User(name, password, institution, false);
            users.put(name, user);
            return user;
        } finally {
            rw.writeLock().unlock();
        }
    }

    public User login(String name, String password) {
        User user = find(name);
        if (user == null || !user.password.equals(password))
            return null;
        return user;
    }

    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        rw.readLock().lock();
        try {
            for (User user : users.values())
                if (!user.admin)
                    lines.add(user.name + ": " + user.institution.usage(user));
        } finally {
            rw.readLock().unlock();
        }
        return lines;
    }

    public User find(String name) {
        rw.readLock().lock();
        try {
            return users.get(name);
        } finally {
            rw.readLock().unlock();
        }
    }

    public Institution institution(String name) {
        rw.readLock().lock();
        try {
            return institutions.get(name);
        } finally {
            rw.readLock().unlock();
        }
    }
}
