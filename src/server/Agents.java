package server;

import common.Wire;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Registo dos agentes, agrupados por tipo. O mapa de tipos é lido em cada etapa
 * e só é escrito quando aparece um tipo novo: lock de leitura-escrita.
 */
public class Agents {
    private final Coordinator coordinator;
    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();
    private final Map<String, AgentType> types = new HashMap<>();
    private int nextId = 1;

    public Agents(Coordinator coordinator) {
        this.coordinator = coordinator;
    }

    private AgentType type(String name) {
        rw.readLock().lock();
        try {
            return types.get(name);
        } finally {
            rw.readLock().unlock();
        }
    }

    private List<AgentType> allTypes() {
        rw.readLock().lock();
        try {
            return new ArrayList<>(types.values());
        } finally {
            rw.readLock().unlock();
        }
    }

    public List<Integer> addRelay(String host, int port) throws IOException {
        List<String> specs;
        try (Socket socket = new Socket(host, port)) {
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            Wire.writeStrings(out, List.of());   // tipos: nenhum
            Wire.writeStrings(out, List.of());   // input: nenhum
            out.flush();
            specs = Wire.readStrings(new DataInputStream(socket.getInputStream()));
        }
        Set<String> localTypes = new HashSet<>();
        for (int i = 0; i < specs.size(); i += 2)
            localTypes.add(specs.get(i));
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < specs.size(); i += 2)
            ids.add(add(specs.get(i), host, port, Integer.parseInt(specs.get(i + 1)), localTypes));
        return ids;
    }

    public int add(String typeName, String host, int port, int capacity, Set<String> localTypes)
            throws IOException {
        List<Socket> sockets = new ArrayList<>();
        try {
            for (int i = 0; i < capacity; i++)
                sockets.add(new Socket(host, port));
        } catch (IOException e) {
            for (Socket socket : sockets)
                socket.close();
            throw e;
        }
        Agent agent;
        rw.writeLock().lock();
        try {
            AgentType type = types.get(typeName);
            if (type == null) {
                type = new AgentType(typeName);
                types.put(typeName, type);
            }
            agent = new Agent(nextId++, type, host, port, capacity, localTypes);
        } finally {
            rw.writeLock().unlock();
        }
        agent.type.lock.lock();
        try {
            agent.type.agents.add(agent);
        } finally {
            agent.type.lock.unlock();
        }
        for (Socket socket : sockets)
            new Thread(new AgentWorker(agent, socket, coordinator)).start();
        return agent.id;
    }

    public boolean remove(int id, Session session, int tag) {
        for (AgentType type : allTypes()) {
            type.lock.lock();
            try {
                for (Agent agent : type.agents) {
                    if (agent.id == id) {
                        if (agent.removing)
                            return false;
                        agent.removing = true;
                        agent.removalSession = session;
                        agent.removalTag = tag;
                        type.hasWork.signalAll();
                        return true;
                    }
                }
            } finally {
                type.lock.unlock();
            }
        }
        return false;
    }

    public boolean hasAgents(String typeName) {
        AgentType type = type(typeName);
        if (type == null)
            return false;
        type.lock.lock();
        try {
            return !type.agents.isEmpty();
        } finally {
            type.lock.unlock();
        }
    }

    public boolean enqueue(Job job) {
        AgentType type = type(job.type());
        if (type == null)
            return false;
        type.lock.lock();
        try {
            if (type.agents.isEmpty())
                return false;
            type.queue.add(job);
            type.hasWork.signal();
            return true;
        } finally {
            type.lock.unlock();
        }
    }

    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        for (AgentType type : allTypes()) {
            type.lock.lock();
            try {
                lines.add("tipo " + type.name + ": " + type.agents.size() + " agente(s), "
                        + type.queue.size() + " etapa(s) em fila");
                for (Agent agent : type.agents)
                    lines.add("  agente " + agent.id + " em " + agent.host + ":" + agent.port
                            + ", " + agent.busy + "/" + agent.capacity + " em execução"
                            + (agent.localTypes != null ? ", via relé" : "")
                            + (agent.removing ? ", a ser removido" : ""));
            } finally {
                type.lock.unlock();
            }
        }
        return lines;
    }
}
