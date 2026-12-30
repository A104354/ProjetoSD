package test;

import client.Client;
import common.Graph;
import client.ServiceException;
import client.TaskListener;
import relay.Relay;

import java.util.List;

/** Testes de ponta a ponta: agentes, grafos, tokens, estado e remoção de agentes. */
public class SistemaTest {
    static final int PORT = 23457;

    static void check(boolean condition, String what) {
        if (!condition)
            throw new AssertionError("FALHOU: " + what);
        System.out.println("ok: " + what);
    }

    interface Action {
        void run() throws Exception;
    }

    /** Devolve a mensagem de erro do servidor, ou null se não houve erro. */
    static String errorOf(Action action) throws Exception {
        try {
            action.run();
            return null;
        } catch (ServiceException e) {
            return e.getMessage();
        }
    }

    /** O grafo do enunciado: A -> (B, C) -> A. */
    /** O grafo do enunciado: A -> (B, C) -> A. */
    static Graph diamond() {
        return new Graph().add("1", "A").add("2", "B", "1").add("3", "C", "1").add("4", "A", "2", "3");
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

    static boolean isDiamondResult(List<String> out, String in) {
        return out.equals(List.of("A(B(A(" + in + ")),C(A(" + in + ")))"))
                || out.equals(List.of("A(C(A(" + in + ")),B(A(" + in + ")))"));
    }

    /** Regista avisos de bloqueio e retoma. */
    static class Flags implements TaskListener {
        volatile boolean blocked, resumed;
        public void blocked() { blocked = true; }
        public void resumed() { resumed = true; }
    }

    static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 200 && !condition.getAsBoolean(); i++)
            Thread.sleep(20);
    }

    public static void main(String[] args) throws Exception {
        startServer(PORT, 1, 100, 150, "segredo");

        TestAgent.start("A", 24001, 5);
        TestAgent.start("B", 24002, 5);
        TestAgent.start("C", 24003, 5);
        TestAgent.start("S", 24004, 600);

        Client admin = new Client("localhost", PORT);
        admin.login("admin", "segredo");
        Client ana = new Client("localhost", PORT);
        ana.register("ana", "pw", "UMinho");

        // ---- agentes ----
        check("Sem agentes registados do tipo A".equals(errorOf(() -> ana.submit(diamond(), List.of("x"), null))),
                "tarefa com tipo sem agentes dá erro");
        check("Operação não permitida".equals(errorOf(() -> ana.addAgent("A", "localhost", 24001, 2))),
                "só o administrador regista agentes");
        check(errorOf(() -> admin.addAgent("Z", "localhost", 1, 1)) != null, "agente inalcançável dá erro");
        admin.addAgent("A", "localhost", 24001, 2);
        admin.addAgent("B", "localhost", 24002, 1);
        admin.addAgent("C", "localhost", 24003, 1);
        int slowId = admin.addAgent("S", "localhost", 24004, 1);

        // ---- grafos ----
        check(isDiamondResult(ana.submit(diamond(), List.of("x"), null), "x"), "grafo do enunciado dá o resultado certo");
        Graph twoEntries = new Graph().add("1", "A").add("2", "B");
        check(errorOf(() -> ana.submit(twoEntries, List.of("x"), null)) != null, "grafo com duas entradas é recusado");

        // ---- cliente multi-threaded ----
        int threads = 20;
        boolean[] good = new boolean[threads];
        Thread[] ts = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            int id = i;
            ts[i] = new Thread(() -> {
                try {
                    good[id] = isDiamondResult(ana.submit(diamond(), List.of("t" + id), null), "t" + id);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            ts[i].start();
        }
        for (Thread t : ts)
            t.join();
        boolean allGood = true;
        for (boolean g : good)
            allGood &= g;
        check(allGood, threads + " tarefas concorrentes na mesma conexão dão os resultados certos");

        // ---- limite por cliente (LC=100; cada tarefa gasta 4) ----
        Client bob = new Client("localhost", PORT);
        bob.register("bob", "pw", "Outra");
        for (int i = 0; i < 25; i++)
            bob.submit(diamond(), List.of("b"), null);
        Flags bobFlags = new Flags();
        List<?>[] bobResult = new List<?>[1];
        Thread bobTask = new Thread(() -> {
            try {
                bobResult[0] = bob.submit(diamond(), List.of("b"), bobFlags);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        bobTask.start();
        waitUntil(() -> bobFlags.blocked);
        check(bobFlags.blocked && bobResult[0] == null, "tarefa que excede LC bloqueia e o cliente é avisado");
        List<String> bobStatus = bob.status();
        check(bobStatus.get(0).contains("100/100") && bobStatus.get(1).contains("bloqueada"),
                "o estado mostra o consumo e a tarefa bloqueada: " + bobStatus);
        admin.newClientWindow("bob");
        bobTask.join(5000);
        check(bobFlags.resumed && bobResult[0] != null, "nova janela do cliente retoma a tarefa e o cliente é avisado");

        // ---- limite por instituição (LI=150; "Outra" já gastou 104) ----
        Client carla = new Client("localhost", PORT);
        carla.register("carla", "pw", "Outra");
        for (int i = 0; i < 11; i++)
            carla.submit(diamond(), List.of("c"), null);
        Flags carlaFlags = new Flags();
        List<?>[] carlaResult = new List<?>[1];
        Thread carlaTask = new Thread(() -> {
            try {
                carlaResult[0] = carla.submit(diamond(), List.of("c"), carlaFlags);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        carlaTask.start();
        waitUntil(() -> carlaFlags.blocked);
        check(carlaFlags.blocked && carlaResult[0] == null, "tarefa que excede LI bloqueia a meio do grafo");
        admin.newClientWindow("carla");
        Thread.sleep(200);
        check(carlaResult[0] == null, "nova janela do cliente não chega quando o limite é o da instituição");
        admin.newInstitutionWindow("Outra");
        carlaTask.join(5000);
        check(carlaFlags.resumed && carlaResult[0] != null, "nova janela da instituição retoma a tarefa");

        // ---- remoção de agente com RPC em curso ----
        Graph slow = new Graph().add("1", "S");
        List<?>[] slowResult = new List<?>[1];
        Thread slowTask = new Thread(() -> {
            try {
                slowResult[0] = ana.submit(slow, List.of("x"), null);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        slowTask.start();
        Thread.sleep(150);
        check(admin.status().toString().contains("ocupado 1/1"), "o administrador vê o agente ocupado");
        long start = System.currentTimeMillis();
        admin.removeAgent(slowId);
        long waited = System.currentTimeMillis() - start;
        slowTask.join(5000);
        check(waited >= 300 && List.of("S(x)").equals(slowResult[0]),
                "a remoção espera pelo RPC em curso (" + waited + " ms) e a etapa termina bem");
        check("Sem agentes registados do tipo S".equals(errorOf(() -> ana.submit(slow, List.of("x"), null))),
                "depois da remoção o tipo fica sem agentes");
        check(errorOf(() -> admin.removeAgent(slowId)) != null, "remover um agente inexistente dá erro");

        // ---- relé: etapas seguidas na mesma máquina não passam pelo servidor ----
        TestAgent.start("X", 24011, 5);
        TestAgent.start("Y", 24012, 5);
        Relay relay = new Relay(24010, "X:24011:2", "Y:24012:1");
        Thread relayThread = new Thread(() -> {
            try {
                relay.run();
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        relayThread.setDaemon(true);
        relayThread.start();
        check(admin.addRelay("localhost", 24010).size() == 2, "o relé regista um agente por tipo local");
        Graph chain = new Graph().add("1", "X").add("2", "Y", "1").add("3", "X", "2").add("4", "A", "3");
        String before = ana.status().get(0);
        check(List.of("A(X(Y(X(r))))").equals(ana.submit(chain, List.of("r"), null)) && relay.localHandoffs() == 2,
                "cadeia X->Y->X corre toda no relé (2 passagens locais) e o resultado está certo");
        check(!before.equals(ana.status().get(0)) && ana.status().get(0).contains("89/100"),
                "as etapas da cadeia consomem tokens: " + ana.status().get(0));
        Graph fork = new Graph().add("1", "X").add("2", "Y", "1").add("3", "B", "1").add("4", "A", "2", "3");
        List<String> forkOut = ana.submit(fork, List.of("m"), null);
        check((forkOut.equals(List.of("A(Y(X(m)),B(X(m)))")) || forkOut.equals(List.of("A(B(X(m)),Y(X(m)))")))
                && relay.localHandoffs() == 2, "etapa com duas sucessoras não é encadeada");

        System.out.println("estado do administrador: " + admin.status());
        System.out.println("TODOS OS TESTES PASSARAM");
        System.exit(0);   // o servidor de teste tem threads que nunca terminam
    }
}
