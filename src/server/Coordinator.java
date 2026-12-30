package server;

import common.Graph;
import common.Msg;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Orquestra as tarefas. Não tem threads próprias: cada método corre na thread
 * que o chama (a leitora de um cliente ou a thread de um agente) e nunca bloqueia
 * à espera de tokens nem de agentes. Uma etapa que não pode avançar fica guardada
 * numa lista (tokens) ou numa fila (agente) até alguém a fazer avançar.
 */
public class Coordinator {
    public final Users users;
    public final Agents agents = new Agents(this);

    private final Lock lock = new ReentrantLock();
    private final Map<Integer, Task> tasks = new HashMap<>();
    private int nextTaskId = 1;

    public Coordinator(Users users) {
        this.users = users;
    }

    public void submit(Session session, int tag, User user, Graph graph, List<String> input) {
        String problem = user.admin ? "o administrador não submete tarefas" : graph.validate();
        for (int i = 0; problem == null && i < graph.size(); i++)
            if (!agents.hasAgents(graph.step(i).type))
                problem = "não há agentes registados do tipo " + graph.step(i).type;
        if (problem != null) {
            session.reply(tag, Msg.ERROR, List.of(problem));
            return;
        }
        Task task;
        lock.lock();
        try {
            task = new Task(nextTaskId++, user, graph, session, tag);
            tasks.put(task.id, task);
        } finally {
            lock.unlock();
        }
        dispatch(new Job(task, 0, input));
    }

    private void dispatch(Job job) {
        if (job.task.isPaid(job.step) || job.task.user.institution.consumeOrBlock(job))
            run(job);
    }

    void run(Job job) {
        if (!agents.enqueue(job))
            failed(job.task, "não há agentes registados do tipo " + job.type());
    }

    public void completed(Task task, List<Integer> chain, List<String> output) {
        List<Job> ready = task.complete(chain, output);
        if (task.isFinished())
            forget(task);
        for (Job next : ready)
            dispatch(next);
    }

    public void failed(Task task, String message) {
        task.fail(message);
        forget(task);
    }

    private void forget(Task task) {
        lock.lock();
        try {
            tasks.remove(task.id);
        } finally {
            lock.unlock();
        }
    }

    public void cancel(Session session) {
        List<Task> mine = new ArrayList<>();
        lock.lock();
        try {
            for (Task task : tasks.values())
                if (task.belongsTo(session))
                    mine.add(task);
        } finally {
            lock.unlock();
        }
        for (Task task : mine) {
            task.cancel();
            forget(task);
        }
    }

    public boolean newWindow(String kind, String name) {
        List<Job> resumed;
        if (kind.equals(Msg.WINDOW_CLIENT)) {
            User user = users.find(name);
            if (user == null || user.admin)
                return false;
            resumed = user.institution.newWindow(user);
        } else {
            Institution institution = users.institution(name);
            if (institution == null)
                return false;
            resumed = institution.newWindow(null);
        }
        for (Job job : resumed) {
            run(job);
        }
        return true;
    }

    public List<String> status(User user) {
        List<Task> snapshot;
        lock.lock();
        try {
            snapshot = new ArrayList<>(tasks.values());
        } finally {
            lock.unlock();
        }
        List<String> lines = new ArrayList<>();
        if (user.admin) {
            lines.add(snapshot.size() + " tarefa(s) em curso");
            lines.addAll(agents.describe());
            lines.addAll(users.describe());
        } else {
            lines.add(user.institution.usage(user));
            for (Task task : snapshot)
                if (task.user == user)
                    lines.add(task.describe());
        }
        return lines;
    }
}
