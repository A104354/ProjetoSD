package server;

import common.Graph;
import common.Msg;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Uma tarefa em execução. Várias etapas podem terminar ao mesmo tempo em threads
 * de agentes diferentes, por isso o progresso é protegido por um lock da tarefa.
 */
public class Task {
    public final int id;
    public final User user;
    public final Graph graph;
    private final Session session;
    private final int tag;

    private final Lock lock = new ReentrantLock();
    private final List<List<Integer>> successors;
    private final int[] pending;        
    private final List<List<String>> inputs;
    private final boolean[] paid;
    private int done = 0;
    private int blocked = 0;
    private boolean finished = false;

    public Task(int id, User user, Graph graph, Session session, int tag) {
        this.id = id;
        this.user = user;
        this.graph = graph;
        this.session = session;
        this.tag = tag;
        this.successors = graph.successors();
        this.pending = new int[graph.size()];
        this.paid = new boolean[graph.size()];
        this.inputs = new ArrayList<>();
        for (int i = 0; i < graph.size(); i++) {
            pending[i] = graph.step(i).deps.length;
            inputs.add(new ArrayList<>());
        }
    }

    public List<Integer> chainFrom(int step, Set<String> localTypes) {
        List<Integer> chain = new ArrayList<>();
        chain.add(step);
        while (successors.get(step).size() == 1) {
            int next = successors.get(step).get(0);
            if (graph.step(next).deps.length != 1 || !localTypes.contains(graph.step(next).type)
                    || (!paid[next] && !user.institution.tryConsume(user)))
                break;
            paid[next] = true;
            chain.add(next);
            step = next;
        }
        return chain;
    }

    public boolean isPaid(int step) {
        return paid[step];
    }

    public boolean belongsTo(Session s) {
        return session == s;
    }

    public void cancel() {
        lock.lock();
        try {
            finished = true;
        } finally {
            lock.unlock();
        }
    }

    public List<Job> complete(List<Integer> chain, List<String> output) {
        List<Job> ready = new ArrayList<>();
        int step = chain.get(chain.size() - 1);
        lock.lock();
        try {
            if (finished)
                return ready;
            done += chain.size();
            if (step == graph.exit()) {
                finished = true;
                session.reply(tag, Msg.RESULT, output);
                return ready;
            }
            for (int next : successors.get(step)) {
                inputs.get(next).addAll(output);
                if (--pending[next] == 0)
                    ready.add(new Job(this, next, inputs.get(next)));
            }
            return ready;
        } finally {
            lock.unlock();
        }
    }

    public void fail(String message) {
        lock.lock();
        try {
            if (finished)
                return;
            finished = true;
            session.reply(tag, Msg.ERROR, List.of(message));
        } finally {
            lock.unlock();
        }
    }

    public void stepBlocked() {
        lock.lock();
        try {
            if (++blocked == 1 && !finished)
                session.reply(tag, Msg.BLOCKED, List.of());
        } finally {
            lock.unlock();
        }
    }

    public void stepResumed() {
        lock.lock();
        try {
            if (--blocked == 0 && !finished)
                session.reply(tag, Msg.RESUMED, List.of());
        } finally {
            lock.unlock();
        }
    }

    public boolean isFinished() {
        lock.lock();
        try {
            return finished;
        } finally {
            lock.unlock();
        }
    }

    public String describe() {
        lock.lock();
        try {
            return "tarefa " + id + ": " + done + "/" + graph.size() + " etapas concluídas, "
                    + (blocked > 0 ? "bloqueada por falta de tokens" : "em execução");
        } finally {
            lock.unlock();
        }
    }
}
