package relay;

import common.Protocol;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Relé: corre na mesma máquina que um conjunto de agentes e fica entre eles e o
 * servidor de coordenação. Recebe do servidor uma lista de tipos e um input, executa
 * essas etapas de seguida nos agentes locais (o output de uma é o input da seguinte)
 * e devolve só o output da última. Assim os resultados intermédios não saem da máquina.
 * Os agentes não são alterados: o relé fala com eles o protocolo normal.
 */
public class Relay {

    /** Uma conexão a um agente local, aberta quando é precisa. */
    private static class AgentConn {
        final int port;
        Socket socket;
        DataInputStream in;
        DataOutputStream out;

        AgentConn(int port) {
            this.port = port;
        }

        void open() throws IOException {
            if (socket != null)
                return;
            Socket s = new Socket("localhost", port);
            in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
            socket = s;
        }

        void reset() {
            try {
                if (socket != null)
                    socket.close();
            } catch (IOException e) {
                // já estava fechada
            }
            socket = null;
        }
    }

    /** As conexões livres a um agente local. Quem precisa de uma espera até haver. */
    private static class Pool {
        final int capacity;
        final Lock lock = new ReentrantLock();
        final Condition available = lock.newCondition();
        final Deque<AgentConn> free = new ArrayDeque<>();

        Pool(int capacity) {
            this.capacity = capacity;
        }

        AgentConn take() throws InterruptedException {
            lock.lock();
            try {
                while (free.isEmpty())
                    available.await();
                return free.poll();
            } finally {
                lock.unlock();
            }
        }

        void give(AgentConn conn) {
            lock.lock();
            try {
                free.add(conn);
                available.signal();
            } finally {
                lock.unlock();
            }
        }
    }

    private final ServerSocket serverSocket;
    private final Map<String, Pool> pools = new HashMap<>();   // só é escrito no construtor
    private final Lock statsLock = new ReentrantLock();
    private int localHandoffs = 0;   // outputs que passaram de uma etapa à seguinte sem sair da máquina

    /** Cada agente local é descrito por "tipo:porto:capacidade". */
    public Relay(int port, String... agentSpecs) throws IOException {
        for (String spec : agentSpecs) {
            String[] parts = spec.split(":");
            Pool pool = new Pool(Integer.parseInt(parts[2]));
            for (int i = 0; i < pool.capacity; i++)
                {
                AgentConn conn = new AgentConn(Integer.parseInt(parts[1]));
                conn.open();
                pool.free.add(conn);
            }
            pools.put(parts[0], pool);
        }
        serverSocket = new ServerSocket(port);
    }

    public void run() throws IOException {
        while (true) {
            Socket socket = serverSocket.accept();
            new Thread(() -> serve(socket)).start();
        }
    }

    /** Trata os pedidos de uma conexão do servidor de coordenação, um de cada vez. */
    private void serve(Socket socket) {
        try (socket) {
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            while (true) {
                List<String> types = Protocol.readList(in);
                List<String> data = Protocol.readList(in);
                if (types.isEmpty()) {
                    data = describe();
                } else {
                    for (String type : types)
                        data = call(type, data);
                    count(types.size() - 1);
                }
                Protocol.writeList(out, data);
                out.flush();
            }
        } catch (IOException | InterruptedException e) {
            // o servidor fechou a conexão, ou um agente local falhou
        }
    }

    /** Um RPC a um agente local do tipo indicado. */
    private List<String> call(String type, List<String> input) throws IOException, InterruptedException {
        Pool pool = pools.get(type);
        if (pool == null)
            throw new IOException("não há agente local do tipo " + type);
        AgentConn conn = pool.take();
        boolean ok = false;
        try {
            conn.open();
            Protocol.writeList(conn.out, input);
            conn.out.flush();
            List<String> output = Protocol.readList(conn.in);
            ok = true;
            return output;
        } finally {
            if (!ok)
                conn.reset();   // volta a ligar da próxima vez
            pool.give(conn);
        }
    }

    /** Os tipos e capacidades locais: tipo, capacidade, tipo, capacidade, ... */
    private List<String> describe() {
        List<String> specs = new ArrayList<>();
        for (Map.Entry<String, Pool> entry : pools.entrySet()) {
            specs.add(entry.getKey());
            specs.add(String.valueOf(entry.getValue().capacity));
        }
        return specs;
    }

    private void count(int handoffs) {
        statsLock.lock();
        try {
            localHandoffs += handoffs;
        } finally {
            statsLock.unlock();
        }
    }

    public int localHandoffs() {
        statsLock.lock();
        try {
            return localHandoffs;
        } finally {
            statsLock.unlock();
        }
    }

    /** Argumentos: porto, seguido de um "tipo:porto:capacidade" por agente local. */
    public static void main(String[] args) throws IOException {
        String[] specs = new String[args.length - 1];
        System.arraycopy(args, 1, specs, 0, specs.length);
        System.out.println("Relé no porto " + args[0] + " para os agentes locais " + List.of(specs));
        new Relay(Integer.parseInt(args[0]), specs).run();
    }
}
