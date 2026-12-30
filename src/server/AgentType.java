package server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Um tipo de etapa: a fila de etapas à espera de agente e os agentes desse tipo.
 * Cada tipo tem o seu lock e a sua condição, por isso uma etapa do tipo "A"
 * só acorda uma thread de um agente do tipo "A".
 */
public class AgentType {
    public final String name;
    final Lock lock = new ReentrantLock();
    final Condition hasWork = lock.newCondition();
    final Deque<Job> queue = new ArrayDeque<>();
    final List<Agent> agents = new ArrayList<>();

    public AgentType(String name) {
        this.name = name;
    }
}
