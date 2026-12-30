package server;

import java.util.List;

/** Uma etapa de uma tarefa pronta a executar, com o input já completo. */
public class Job {
    public final Task task;
    public final int step;
    public final List<String> input;
    int attempts = 0;   // RPCs falhados; só a thread que tem a etapa lhe mexe

    public Job(Task task, int step, List<String> input) {
        this.task = task;
        this.step = step;
        this.input = input;
    }

    public String type() {
        return task.graph.step(step).type;
    }
}
