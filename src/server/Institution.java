package server;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Uma instituição: o seu consumo, o consumo dos seus clientes e as etapas à espera
 * de tokens. Um único lock protege tudo isto, por isso os dois limites (cliente e
 * instituição) são verificados e atualizados de forma atómica, sem ordem de locks.
 * Instituições diferentes não competem pelo mesmo lock.
 */
public class Institution {
    public final String name;
    private final int stepCost;      // T
    private final int clientLimit;   // LC
    private final int limit;         // LI

    private final Lock lock = new ReentrantLock();
    private int used = 0;
    private final List<Job> blocked = new ArrayList<>();

    public Institution(String name, int stepCost, int clientLimit, int limit) {
        this.name = name;
        this.stepCost = stepCost;
        this.clientLimit = clientLimit;
        this.limit = limit;
    }

    private boolean fits(User user) {
        return user.used + stepCost <= clientLimit && used + stepCost <= limit;
    }

    public boolean tryConsume(User user) {
        lock.lock();
        try {
            if (!fits(user))
                return false;
            user.used += stepCost;
            used += stepCost;
            return true;
        } finally {
            lock.unlock();
        }
    }

    public boolean consumeOrBlock(Job job) {
        lock.lock();
        try {
            if (tryConsume(job.task.user))
                return true;
            blocked.add(job);
            job.task.stepBlocked();
            return false;
        } finally {
            lock.unlock();
        }
    }

    public List<Job> newWindow(User user) {
        List<Job> resumed = new ArrayList<>();
        lock.lock();
        try {
            if (user == null)
                used = 0;
            else
                user.used = 0;
            Iterator<Job> it = blocked.iterator();
            while (it.hasNext()) {
                Job job = it.next();
                if (job.task.isFinished()) {
                    it.remove();
                } else if (tryConsume(job.task.user)) {
                    it.remove();
                    job.task.stepResumed();
                    resumed.add(job);
                }
            }
            return resumed;
        } finally {
            lock.unlock();
        }
    }

    public String usage(User user) {
        lock.lock();
        try {
            return "consumo do cliente: " + user.used + "/" + clientLimit
                    + ", consumo da instituição " + name + ": " + used + "/" + limit;
        } finally {
            lock.unlock();
        }
    }
}
