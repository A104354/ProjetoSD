package server;

import common.Msg;
import common.Wire;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * Thread dona de uma conexão a um agente. Vai buscar etapas à fila do tipo,
 * faz o RPC (um de cada vez nesta conexão) e entrega o output ao coordenador.
 * Um agente com capacidade N tem N destas threads.
 */
public class AgentWorker implements Runnable {
    private final Agent agent;
    private final AgentType type;
    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;
    private final Coordinator coordinator;

    public AgentWorker(Agent agent, Socket socket, Coordinator coordinator) {
        this.agent = agent;
        this.type = agent.type;
        this.socket = socket;
        this.coordinator = coordinator;
    }

    @Override
    public void run() {
        try {
            open();
            while (true) {
                Job job = nextJob();
                if (job == null)
                    return;
                if (job.task.isFinished()) {
                    finished(false);
                    continue;
                }
                List<Integer> chain = List.of(job.step);
                List<String> output;
                try {
                    if (agent.localTypes != null) {
                        chain = job.task.chainFrom(job.step, agent.localTypes);
                        List<String> types = new ArrayList<>();
                        for (int step : chain)
                            types.add(job.task.graph.step(step).type);
                        Wire.writeStrings(out, types);
                    }
                    Wire.writeStrings(out, job.input);
                    out.flush();
                    output = Wire.readStrings(in);
                } catch (IOException e) {
                    if (recover(job))
                        continue;
                    return;
                }
                finished(false);
                coordinator.completed(job.task, chain, output);
            }
        } catch (IOException | InterruptedException e) {
        } finally {
            leave();
        }
    }

    private Job nextJob() throws InterruptedException {
        type.lock.lock();
        try {
            while (type.queue.isEmpty() && !agent.removing)
                type.hasWork.await();
            if (agent.removing)
                return null;
            agent.busy++;
            return type.queue.poll();
        } finally {
            type.lock.unlock();
        }
    }

    private void open() throws IOException {
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    private boolean recover(Job job) {
        boolean connected = false;
        try {
            socket.close();
            if (!isRemoving()) {
                socket = new Socket(agent.host, agent.port);
                open();
                connected = true;
            }
        } catch (IOException e) {
        }
        finished(!connected);
        if (++job.attempts < 3)
            coordinator.run(job);
        else
            coordinator.failed(job.task, "a etapa falhou " + job.attempts + " vezes");
        return connected;
    }

    private boolean isRemoving() {
        type.lock.lock();
        try {
            return agent.removing;
        } finally {
            type.lock.unlock();
        }
    }

    private void finished(boolean unreachable) {
        type.lock.lock();
        try {
            agent.busy--;
            if (unreachable && !agent.removing) {
                agent.removing = true;
                type.hasWork.signalAll();
            }
        } finally {
            type.lock.unlock();
        }
    }

    private void leave() {
        List<Job> orphans = new ArrayList<>();
        Session toNotify = null;
        type.lock.lock();
        try {
            if (--agent.active == 0) {
                type.agents.remove(agent);
                if (type.agents.isEmpty()) {     
                    orphans.addAll(type.queue);
                    type.queue.clear();
                }
                toNotify = agent.removalSession;
            }
        } finally {
            type.lock.unlock();
        }
        try {
            socket.close();
        } catch (IOException e) {
            // já estava fechado
        }
        for (Job job : orphans)
            coordinator.failed(job.task, "não há agentes registados do tipo " + type.name);
        if (toNotify != null)
            toNotify.reply(agent.removalTag, Msg.OK, List.of());
    }
}
