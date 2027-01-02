package test;

import client.Client;
import client.ServiceException;
import common.Graph;
import relay.Relay;

import java.io.*;
import java.util.*;

/**
 * Testa o servidor com o programa "agent" dos docentes, que não está no repositório.
 * Uso: java -ea -cp out test.AgenteRealTest caminho/para/agent.jar
 * O agente responde a cada String com "String->tipo".
 */
public class AgenteRealTest {
    static final int PORT = 23495;
    static String jar;
    static final List<Process> processes = new ArrayList<>();

    /** Arranca um agente. Com -i só responde a cada pedido depois de uma linha no seu stdin. */
    static Process agent(String type, int port, int n, String... extra) throws Exception {
        List<String> command = new ArrayList<>(List.of("java", "-jar", jar, type, "" + port, "" + n));
        command.addAll(List.of(extra));
        Process p = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        processes.add(p);
        Thread.sleep(700);
        return p;
    }

    static void enter(Process p) throws IOException {
        p.getOutputStream().write('\n');
        p.getOutputStream().flush();
    }

    static Graph diamond() {
        return new Graph().add("1", "A").add("2", "B", "1").add("3", "C", "1").add("4", "A", "2", "3");
    }

    static boolean isDiamond(List<String> out, String in) {
        String b = in + "->A->B->A", c = in + "->A->C->A";
        return out.equals(List.of(b, c)) || out.equals(List.of(c, b));
    }

    /** Uma tarefa de uma etapa do tipo indicado, numa thread à parte. */
    static List<Object> background(Client c, String type, String input) {
        List<Object> result = Collections.synchronizedList(new ArrayList<>());
        Thread t = new Thread(() -> {
            try {
                result.add(c.submit(new Graph().add("1", type), List.of(input), null));
            } catch (Exception e) {
                result.add(e.getMessage());
            }
        });
        t.setDaemon(true);
        t.start();
        return result;
    }

    public static void main(String[] args) throws Exception {
        TestDeadline.start(180, "AgenteRealTest");
        if (args.length != 1 || !new File(args[0]).isFile()) {
            System.err.println("Uso: java -ea -cp out test.AgenteRealTest caminho/para/agent.jar");
            System.exit(2);
        }
        jar = args[0];
        Runtime.getRuntime().addShutdownHook(new Thread(() -> processes.forEach(Process::destroy)));
        SistemaTest.startServer(PORT, 1, 100000, 100000, "segredo");
        agent("A", 24401, 4);
        agent("B", 24402, 2);
        agent("C", 24403, 2);
        Client admin = new Client("localhost", PORT);
        admin.login("admin", "segredo");
        Client ana = new Client("localhost", PORT);
        ana.register("ana", "pw", "UM");
        admin.addAgent("A", "localhost", 24401, 4);
        admin.addAgent("B", "localhost", 24402, 2);
        admin.addAgent("C", "localhost", 24403, 2);

        // Sucesso: registos válidos; Falha: capacidade inválida e grafo sem tipo disponível.
        SistemaTest.check(SistemaTest.errorOf(() -> admin.addAgent("A", "localhost", 24401, 0)) != null,
                "Falha: capacidade zero rejeitada");
        SistemaTest.check(SistemaTest.errorOf(() -> ana.submit(new Graph().add("1", "Z"), List.of("x"), null)) != null,
                "Falha: tipo inexistente");
        SistemaTest.check(isDiamond(ana.submit(diamond(), List.of("x"), null), "x"), "grafo do enunciado");
        SistemaTest.check(ana.submit(new Graph().add("1", "A"), List.of("olá", "", "ção 世界"), null)
                .equals(List.of("olá->A", "->A", "ção 世界->A")), "várias Strings, vazia e com acentos");
        List<String> big = Collections.nCopies(100, "y".repeat(50_000));
        SistemaTest.check(ana.submit(new Graph().add("1", "A"), big, null).size() == 100, "Sucesso: input de 5 MB");
        boolean invalidUtf = false;
        try { ana.submit(new Graph().add("1", "A"), List.of("x".repeat(65536)), null); }
        catch (UTFDataFormatException e) { invalidUtf = true; }
        SistemaTest.check(invalidUtf, "Falha: String acima do limite UTF");

        int threads = 20, rounds = 10;
        boolean[] good = new boolean[threads];
        Thread[] ts = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            int id = i;
            ts[i] = new Thread(() -> {
                try {
                    boolean ok = true;
                    for (int r = 0; r < rounds; r++) {
                        ok &= isDiamond(ana.submit(diamond(), List.of(id + "-" + r), null), id + "-" + r);
                        ok &= "Grafo vazio".equals(SistemaTest.errorOf(() -> ana.submit(new Graph(), List.of("x"), null)));
                    }
                    good[id] = ok;
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            ts[i].start();
        }
        for (Thread t : ts)
            t.join(60_000);
        for (Thread t : ts) if (t.isAlive()) throw new AssertionError("Timeout nas tarefas concorrentes");
        boolean all = true;
        for (boolean g : good)
            all &= g;
        SistemaTest.check(all, "Sucesso/Falha: 200 tarefas válidas e 200 inválidas recebem respostas certas");

        // Sucesso: capacidade 2; Falha/edge: exceder N deixa a terceira etapa em espera.
        // capacidade 2: com três pedidos, o terceiro espera na fila do servidor
        Process slow = agent("S", 24404, 2, "-i");
        int slowId = admin.addAgent("S", "localhost", 24404, 2);
        List<Object> r1 = background(ana, "S", "1"), r2 = background(ana, "S", "2"), r3 = background(ana, "S", "3");
        Thread.sleep(500);
        String state = admin.status().toString();
        SistemaTest.check(state.contains("ocupado 2/2") && state.contains("em fila no tipo: 1"),
                "no máximo N etapas em execução, as outras esperam");
        for (int i = 0; i < 3; i++) {
            enter(slow);
            Thread.sleep(300);
        }
        long deadline = System.nanoTime() + 5_000_000_000L;
        while ((r1.isEmpty() || r2.isEmpty() || r3.isEmpty()) && System.nanoTime() < deadline) Thread.sleep(20);
        SistemaTest.check(r1.equals(List.of(List.of("1->S"))) && r2.equals(List.of(List.of("2->S")))
                && r3.equals(List.of(List.of("3->S"))), "Sucesso: as três tarefas terminam com resultados exatos");

        // Sucesso: remoção após RPC; Falha: remover ID já removido.
        List<Object> r4 = background(ana, "S", "4");
        Thread.sleep(300);
        java.util.concurrent.atomic.AtomicBoolean removed = new java.util.concurrent.atomic.AtomicBoolean();
        Thread remover = new Thread(() -> {
            try {
                admin.removeAgent(slowId);
                removed.set(true);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        remover.start();
        Thread.sleep(500);
        SistemaTest.check(!removed.get(), "a remoção não termina com um RPC em curso");
        enter(slow);
        remover.join(5000);
        Thread.sleep(200);
        SistemaTest.check(removed.get() && r4.equals(List.of(List.of("4->S"))), "depois do RPC a remoção completa");

        SistemaTest.check(!remover.isAlive() && SistemaTest.errorOf(() -> admin.removeAgent(slowId)) != null,
                "Falha: remover novamente um agente removido");
        // Falha: agente que morre a meio; Sucesso: outro tipo continua a responder.
        Process dying = agent("D", 24405, 1, "-i");
        admin.addAgent("D", "localhost", 24405, 1);
        List<Object> r5 = background(ana, "D", "5");
        Thread.sleep(300);
        dying.destroyForcibly();
        Thread.sleep(1500);
        SistemaTest.check(r5.size() == 1 && r5.get(0) instanceof String, "agente que morre: erro " + r5);
        boolean rejected = false;
        try {
            ana.submit(new Graph().add("1", "D"), List.of("z"), null);
        } catch (ServiceException e) {
            rejected = true;
        }
        SistemaTest.check(rejected, "o agente morto deixa de estar registado");

        SistemaTest.check(ana.submit(new Graph().add("1", "A"), List.of("vivo"), null).equals(List.of("vivo->A")),
                "Sucesso: agente independente funciona após falha do agente D");
        // Sucesso: relé real; Falha: ligação a relé inexistente.
        SistemaTest.check(SistemaTest.errorOf(() -> admin.addRelay("localhost", 1)) != null, "Falha: relé inalcançável");
        agent("X", 24406, 2);
        agent("Y", 24407, 1);
        Relay relay = new Relay(24410, "X:24406:2", "Y:24407:1");
        Thread relayThread = new Thread(() -> {
            try {
                relay.run();
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
        relayThread.setDaemon(true);
        relayThread.start();
        admin.addRelay("localhost", 24410);
        List<String> chain = ana.submit(new Graph().add("1", "X").add("2", "Y", "1").add("3", "X", "2"),
                List.of("r"), null);
        SistemaTest.check(chain.equals(List.of("r->X->Y->X")) && relay.localHandoffs() == 2, "cadeia pelo relé: " + chain);

        SistemaTest.check(ana.status().size() == 1, "Sucesso: sem tarefas pendentes");
        admin.close(); ana.close();
        System.out.println("TODOS OS TESTES PASSARAM");
        System.exit(0);
    }
}
