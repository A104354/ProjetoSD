package test;

import common.Frame;
import common.Protocol;
import test.ServerProbe.Peer;
import java.io.EOFException;
import java.net.ServerSocket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.*;
import static test.SistemaTest.check;

/** Regressões de tokens e registo de agentes; não necessita de agent.jar. */
public class CriticalTest {
    private static final int TASKS = 2500;
    // Orçamento de teste explícito (não é um limite declarado pelo enunciado).
    private static final int MAX_BLOCKED = Integer.getInteger("test.maxBlocked", 512);
    private static final long MAX_CHARS = Long.getLong("test.maxBlockedChars", 8L * 1024 * 1024);

    static int add(Peer admin, int tag, int port) throws Exception {
        return Integer.parseInt(admin.request(tag, Protocol.ADD_AGENT,
                "A", "127.0.0.1", "" + port, "1").args.get(0));
    }
    static void result(Peer peer, int tag, String value) throws Exception {
        check(peer.expect(tag, Protocol.RESULT).args.equals(List.of("A(" + value + ")")), "resultado correto da etapa " + tag);
    }
    static void empty(Peer peer, int tag) throws Exception {
        // RESULT é colocado no Outbox imediatamente antes de Session.forget().
        long deadline = System.nanoTime() + 2_000_000_000L;
        List<String> state;
        do {
            state = peer.request(tag, Protocol.STATUS).args;
            if (state.size() == 1 && state.get(0).startsWith("cliente ")) break;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        check(state.size() == 1 && state.get(0).startsWith("cliente "), "sem tarefas pendentes: " + state);
    }
    static void noReferences(ServerProbe server, String inst) throws Exception {
        ServerProbe.Retained r = server.retained(inst);
        check(r.stages() == 0 && r.jobs() == 0 && r.chars() == 0, "sem referências na fila de tokens: " + r);
    }

    /** Sucesso: LC e LI são independentes; só depois das duas janelas retoma. */
    static void tokensSucesso() throws Exception {
        try (ServerProbe server = new ServerProbe(1, 1, 1);
             ServerSocket agent = TestAgent.startLimited("A", 1, 0);
             Peer admin = server.peer(); Peer user = server.peer()) {
            admin.admin(); add(admin, 1, agent.getLocalPort()); user.register("ana", "UM");
            user.submit(1, "A", "primeira"); result(user, 1, "primeira");
            for (int tag = 2; tag <= 4; tag++) {
                user.submit(tag, "A", "tarefa-" + tag); user.expect(tag, Protocol.BLOCKED);
            }
            check(server.retained("UM").jobs() == 3, "três tarefas realmente bloqueadas");
            check(user.request(100, Protocol.STATUS).args.stream().filter(s -> s.contains("bloqueada")).count() == 3,
                    "Falha/edge: sem tokens as três etapas continuam bloqueadas");
            Set<Integer> pending = new HashSet<>(List.of(2, 3, 4));
            for (int round = 0; round < 3; round++) {
                admin.request(2 + round * 2, Protocol.NEW_WINDOW_USER, "ana");
                check(user.request(100, Protocol.STATUS).args.stream().filter(s -> s.contains("bloqueada")).count() == pending.size(),
                        "Falha/edge: repor apenas LC não desbloqueia LI");
                admin.request(3 + round * 2, Protocol.NEW_WINDOW_INST, "UM");
                Frame resumed = user.receive();
                check(resumed.type == Protocol.RESUMED && pending.remove(resumed.tag), "Sucesso: retoma uma tarefa pendente");
                result(user, resumed.tag, "tarefa-" + resumed.tag);
                check(server.retained("UM").jobs() == pending.size(), "Sucesso: referência da tarefa retomada removida");
            }
            empty(user, 100); noReferences(server, "UM");
        }
    }

    /** Falha: carga sem tokens tem limite e o fim da sessão liberta referências sem nova janela. */
    static void tokensFalhaVolume() throws Exception {
        try (ServerProbe server = new ServerProbe(1, 1, 1);
             ServerSocket agent = TestAgent.startLimited("A", 1, 0);
             Peer admin = server.peer(); Peer user = server.peer()) {
            admin.admin(); add(admin, 1, agent.getLocalPort()); user.register("carga", "UM");
            user.submit(1, "A", "consumir"); result(user, 1, "consumir");
            int accepted = 0, rejected = 0, peak = 0;
            long peakChars = 0;
            boolean disconnected = false;
            String payload = "x".repeat(8192);
            for (int i = 0; i < TASKS; i++) {
                int tag = i + 2;
                try {
                    user.submit(tag, "A", payload + i);
                    Frame f = user.receive();
                    if (f.tag != tag) throw new AssertionError("Resposta inesperada: " + f.tag);
                    if (f.type == Protocol.BLOCKED) accepted++;
                    else if (f.type == Protocol.ERROR && !f.args.isEmpty() && !f.args.get(0).isBlank()) rejected++;
                    else throw new AssertionError("Resposta inválida sem tokens: " + f.type + " " + f.args);
                } catch (EOFException | SocketException e) {
                    disconnected = true; // admite política de desligar o cliente em sobrecarga
                }
                // Amostra durante a carga; não se mede o heap partilhado com o cliente.
                ServerProbe.Retained r = server.retained("UM");
                peak = Math.max(peak, r.stages()); peakChars = Math.max(peakChars, r.chars());
                if (disconnected) break;
            }
            System.out.printf("carga: aceites=%d rejeitadas=%d desligado=%s pico=%d etapas/%d caracteres%n",
                    accepted, rejected, disconnected, peak, peakChars);
            if (!disconnected) {
                List<String> status = user.request(TASKS + 2, Protocol.STATUS).args;
                check(status.size() - 1 == server.retained("UM").jobs() && status.size() - 1 <= accepted,
                        "estado coincide com as referências bloqueadas e não contém tarefas rejeitadas");
            }
            user.close(); server.awaitClosed(user);
            ServerProbe.Retained after = server.retained("UM");
            // Outro cliente consegue operar, sem abrir uma janela para limpar artificialmente a anterior.
            try (Peer other = server.peer()) {
                other.register("outro", "Outra"); other.submit(1, "A", "vivo");
                result(other, 1, "vivo"); empty(other, 2);
            }
            boolean bounded = peak <= MAX_BLOCKED && peakChars <= MAX_CHARS;
            boolean cleaned = after.stages() == 0 && after.jobs() == 0 && after.chars() == 0;
            boolean overload = rejected > 0 || disconnected;
            check(bounded && cleaned && overload,
                    "Falha: sobrecarga controlada e referências libertadas; limite=" + MAX_BLOCKED + "/" + MAX_CHARS
                    + ", pico=" + peak + "/" + peakChars + ", rejeitadas=" + rejected + ", desligado=" + disconnected
                    + ", após fechar=" + after);
        }
    }

    /** Falha: mesmo sem sobrecarga, desligar uma sessão bloqueada deve cancelar e limpar. */
    static void tokensFalhaCancelamento() throws Exception {
        try (ServerProbe server = new ServerProbe(1, 1, 1);
             ServerSocket agent = TestAgent.startLimited("A", 1, 0);
             Peer admin = server.peer(); Peer user = server.peer()) {
            admin.admin(); add(admin, 1, agent.getLocalPort()); user.register("ana", "UM");
            user.submit(1, "A", "primeira"); result(user, 1, "primeira");
            user.submit(2, "A", "cancelada"); user.expect(2, Protocol.BLOCKED);
            check(server.retained("UM").jobs() == 1, "pré-condição: tarefa na fila");
            user.close(); server.awaitClosed(user);
            noReferences(server, "UM"); // não repor tokens: limpeza independente da janela
        }
    }

    /** Sucesso: único agente com capacidade 1 processa vários pedidos e deixa a fila vazia. */
    static void agenteSucesso() throws Exception {
        try (ServerProbe server = new ServerProbe(1, 100, 100);
             ServerSocket agent = TestAgent.startLimited("A", 1, 15);
             Peer admin = server.peer(); Peer user = server.peer()) {
            admin.admin(); add(admin, 1, agent.getLocalPort()); user.register("ana", "UM");
            verifyTasks(user); verifyAgentState(admin, 2);
        }
    }

    /** Falha: o segundo registo não pode criar um worker numa ligação sem serviço. */
    static void agenteFalhaDuplicado() throws Exception {
        try (ServerProbe server = new ServerProbe(1, 100, 100);
             ServerSocket agent = TestAgent.startLimited("A", 1, 15);
             Peer admin = server.peer(); Peer user = server.peer()) {
            admin.admin(); int first = add(admin, 1, agent.getLocalPort()); user.register("ana", "UM");
            user.submit(1, "A", "antes"); result(user, 1, "antes");
            admin.send(2, Protocol.ADD_AGENT, "A", "127.0.0.1", "" + agent.getLocalPort(), "1");
            Frame duplicate = admin.receive();
            check(duplicate.tag == 2 && (duplicate.type == Protocol.ERROR || duplicate.type == Protocol.OK),
                    "resposta ao registo duplicado");
            if (duplicate.type == Protocol.ERROR)
                check(!duplicate.args.isEmpty() && !duplicate.args.get(0).isBlank(), "duplicado rejeitado com mensagem");
            System.out.println("duplicado: primeiro=" + first + ", resposta=" + duplicate.type + " " + duplicate.args);
            // Não falhar logo por haver dois IDs: tentar executar para reproduzir o bloqueio real.
            verifyTasks(user); verifyAgentState(admin, 3);
        }
    }

    private static void verifyTasks(Peer user) throws Exception {
        final int count = 8;
        Set<Integer> pending = new HashSet<>();
        for (int i = 10; i < 10 + count; i++) { pending.add(i); user.submit(i, "A", "pedido-" + i); }
        try {
            while (!pending.isEmpty()) {
                Frame f = user.receive(); // timeout de leitura: 5 s; watchdog global também ativo
                if (!pending.remove(f.tag) || f.type != Protocol.RESULT
                        || !f.args.equals(List.of("A(pedido-" + f.tag + ")")))
                    throw new AssertionError("Resultado ausente, repetido ou inválido: " + f.tag + " " + f.args);
            }
        } catch (SocketTimeoutException e) {
            throw new AssertionError("Timeout: etapas sem resultado (possíveis órfãs): " + pending, e);
        }
        check(pending.isEmpty(), "as 8 tarefas terminam com o resultado correto"); empty(user, 30);
    }
    private static void verifyAgentState(Peer admin, int tag) throws Exception {
        List<String> lines = admin.request(tag, Protocol.STATUS).args.stream().filter(s -> s.startsWith("agente ")).toList();
        check(lines.size() == 1 && lines.get(0).contains("ocupado 0/1") && lines.get(0).endsWith("em fila no tipo: 0")
                && !lines.get(0).contains("em remoção"), "um agente ativo, sem etapas pendentes: " + lines);
    }

    interface Case { void run() throws Exception; }
    public static void main(String[] args) {
        TestDeadline.start(90, "CriticalTest");
        String[] names = {"Sucesso - tokens", "Falha - volume", "Falha - cancelamento", "Sucesso - agente único", "Falha - duplicado"};
        Case[] cases = {CriticalTest::tokensSucesso, CriticalTest::tokensFalhaVolume, CriticalTest::tokensFalhaCancelamento,
                CriticalTest::agenteSucesso, CriticalTest::agenteFalhaDuplicado};
        int failed = 0;
        for (int i = 0; i < cases.length; i++) {
            System.out.println("\n=== " + names[i] + " ===");
            try { cases[i].run(); }
            catch (Exception | AssertionError e) { failed++; e.printStackTrace(System.out); }
        }
        System.out.printf("CriticalTest: %d/%d casos passaram%n", cases.length - failed, cases.length);
        System.exit(failed == 0 ? 0 : 1);
    }
}
