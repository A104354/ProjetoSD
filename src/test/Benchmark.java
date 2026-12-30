package test;

import client.Client;
import client.Graph;
import common.Protocol;
import common.TaggedConnection;
import relay.Relay;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * Avaliação de desempenho: cargas com operações diferentes, escalabilidade com o
 * número de clientes, efeito do relé e robustez perante um cliente que não lê.
 * Corre tudo na mesma máquina, com agentes de substituição que demoram 2 ms por etapa.
 */
public class Benchmark {
    static final int PORT = 23458;
    static int userCount = 0;

    interface Op {
        void run(Client client, int clientId) throws Exception;
    }

    static Graph diamond() {
        return new Graph().add("1", "A").add("2", "B", "1").add("3", "C", "1").add("4", "A", "2", "3");
    }

    static Graph single(String type) {
        return new Graph().add("1", type);
    }

    static Graph chain(String first, String second) {
        return new Graph().add("1", first).add("2", second, "1").add("3", first, "2");
    }

    /** Arranca o servidor numa thread: porto, T, LC, LI, palavra-passe do administrador. */
    static void startServer(int port, int t, int lc, int li, String pass) throws InterruptedException {
        Thread thread = new Thread(() -> {
            try {
                server.Server.main(new String[]{"" + port, "" + t, "" + lc, "" + li, pass});
            } catch (java.io.IOException e) {
                e.printStackTrace();
            }
        });
        thread.setDaemon(true);
        thread.start();
        Thread.sleep(300);
    }

    static Client newUser() throws Exception {
        Client c = new Client("localhost", PORT);
        c.register("u" + (userCount++), "pw", "bench");
        return c;
    }

    /** Dados com cerca de megabytes MB, em Strings de 50 mil caracteres. */
    static List<String> payload(int megabytes) {
        List<String> strings = new ArrayList<>();
        for (int i = 0; i < megabytes * 20; i++)
            strings.add("x".repeat(50_000));
        return strings;
    }

    /**
     * Corre op perClient vezes em cada um de n clientes concorrentes.
     * Devolve {operações por segundo, latência média em ms}.
     */
    static double[] run(int n, int perClient, boolean sharedConnection, Op op) throws Exception {
        Client shared = sharedConnection ? newUser() : null;
        Client[] clients = new Client[n];
        for (int i = 0; i < n; i++)
            clients[i] = sharedConnection ? shared : newUser();
        long[] latency = new long[n];
        Thread[] threads = new Thread[n];
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            int id = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int r = 0; r < perClient; r++) {
                        long t0 = System.nanoTime();
                        op.run(clients[id], id);
                        latency[id] += System.nanoTime() - t0;
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            threads[i].start();
        }
        for (Thread t : threads)
            t.join();
        double seconds = (System.nanoTime() - start) / 1e9;
        long total = 0;
        for (long l : latency)
            total += l;
        for (Client c : clients)
            c.close();
        return new double[]{n * perClient / seconds, total / 1e6 / (n * perClient)};
    }

    static void row(String label, double[] result) {
        System.out.printf("| %-44s | %10.0f | %10.2f |%n", label, result[0], result[1]);
    }

    static void header(String title) {
        System.out.println("\n### " + title);
        System.out.printf("| %-44s | %10s | %10s |%n", "cenário", "ops/s", "média (ms)");
        System.out.println("|" + "-".repeat(46) + "|" + "-".repeat(12) + "|" + "-".repeat(12) + "|");
    }

    public static void main(String[] args) throws Exception {
        startServer(PORT, 1, 1_000_000_000, 1_000_000_000, "segredo");
        TestAgent.start("A", 25001, 2);
        TestAgent.start("B", 25002, 2);
        TestAgent.start("C", 25003, 2);
        TestAgent.start("ECHO", 25004, 0);
        TestAgent.start("P", 25005, 2);    // P e Q: registados diretamente
        TestAgent.start("Q", 25006, 2);
        TestAgent.start("X", 25007, 2);    // X e Y: iguais, mas atrás de um relé
        TestAgent.start("Y", 25008, 2);
        Relay relay = new Relay(25010, "X:25007:4", "Y:25008:4");
        daemon(() -> relay.run());

        Client admin = new Client("localhost", PORT);
        admin.login("admin", "segredo");
        admin.addAgent("A", "localhost", 25001, 16);
        admin.addAgent("B", "localhost", 25002, 8);
        admin.addAgent("C", "localhost", 25003, 8);
        admin.addAgent("ECHO", "localhost", 25004, 4);
        admin.addAgent("P", "localhost", 25005, 4);
        admin.addAgent("Q", "localhost", 25006, 4);
        admin.addRelay("localhost", 25010);

        List<String> small = List.of("x");
        run(8, 100, false, (c, id) -> c.submit(diamond(), small, null));   // aquecimento da JVM

        header("Escalabilidade: tarefas do enunciado (4 etapas), uma conexão por cliente");
        for (int n : new int[]{1, 2, 4, 8, 16, 32, 64, 128})
            row(n + " clientes", run(n, 100, false, (c, id) -> c.submit(diamond(), small, null)));

        header("Uma só conexão partilhada por várias threads");
        for (int n : new int[]{1, 16, 64})
            row(n + " threads", run(n, 100, true, (c, id) -> c.submit(diamond(), small, null)));

        header("Cargas diferentes, 16 clientes");
        row("só consultas de estado", run(16, 2000, false, (c, id) -> c.status()));
        row("tarefas de 1 etapa", run(16, 200, false, (c, id) -> c.submit(single("A"), small, null)));
        row("tarefas de 4 etapas", run(16, 200, false, (c, id) -> c.submit(diamond(), small, null)));
        row("mistura: 1 tarefa de 4 etapas por 10 consultas", run(16, 1000, false, (c, id) -> {
            if (id % 11 == 0)
                c.submit(diamond(), small, null);
            else
                c.status();
        }));

        header("Relé: cadeia de 3 etapas, 4 clientes");
        List<String> big = payload(2);
        row("direto, dados pequenos", run(4, 100, false, (c, id) -> c.submit(chain("P", "Q"), small, null)));
        row("relé, dados pequenos", run(4, 100, false, (c, id) -> c.submit(chain("X", "Y"), small, null)));
        row("direto, 2 MB de dados", run(4, 25, false, (c, id) -> c.submit(chain("P", "Q"), big, null)));
        row("relé, 2 MB de dados", run(4, 25, false, (c, id) -> c.submit(chain("X", "Y"), big, null)));
        System.out.println("outputs que não saíram da máquina do relé: " + relay.localHandoffs());

        header("Robustez: um cliente que não lê as respostas");
        row("4 clientes normais, antes", run(4, 200, false, (c, id) -> c.submit(diamond(), small, null)));
        int submitted = 40;
        TaggedConnection slow = slowClient(submitted, payload(4));
        row("4 clientes normais, durante", run(4, 200, false, (c, id) -> c.submit(diamond(), small, null)));
        System.gc();
        System.out.println("memória em uso com o cliente lento ligado: "
                + (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024) + " MB");
        row("4 clientes normais, depois", run(4, 200, false, (c, id) -> c.submit(diamond(), small, null)));
        System.exit(0);
    }

    /** Liga-se, regista-se, submete tarefas com resultados grandes e nunca lê as respostas. */
    static TaggedConnection slowClient(int tasks, List<String> input) throws Exception {
        TaggedConnection conn = new TaggedConnection(new Socket("localhost", PORT));
        conn.send(0, Protocol.message(Protocol.REGISTER, o -> {
            o.writeUTF("lento");
            o.writeUTF("pw");
            o.writeUTF("bench");
        }));
        byte[] submit = Protocol.message(Protocol.SUBMIT, o -> {
            o.writeInt(1);
            o.writeUTF("1");
            o.writeUTF("ECHO");
            Protocol.writeList(o, List.of());
            Protocol.writeList(o, input);
        });
        // envia numa thread à parte: o servidor pode deixar de ler deste cliente
        daemon(() -> {
            for (int i = 1; i <= tasks; i++)
                conn.send(i, submit);
        });
        Thread.sleep(1000);
        return conn;
    }

    interface Task {
        void run() throws Exception;
    }

    static void daemon(Task task) {
        Thread t = new Thread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        t.setDaemon(true);
        t.start();
    }
}
