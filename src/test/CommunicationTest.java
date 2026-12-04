package test;

import common.*;
import client.Demultiplexer;
import java.io.IOException;
import java.net.*;
import java.util.List;

public final class CommunicationTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        String[] credentials = Serializer.readCredentials(Serializer.credentials("alice", "pass", "UMinho"));
        check(credentials[0].equals("alice") && credentials[2].equals("UMinho"), "Credenciais");
        check(Serializer.readStrings(Serializer.strings(List.of("Olá", "", "世界"))).equals(List.of("Olá", "", "世界")), "Strings");
        Serializer.TaskData graph = new Serializer.TaskData(
                List.of(new Serializer.Stage(0, "A"), new Serializer.Stage(1, "B"),
                        new Serializer.Stage(2, "C"), new Serializer.Stage(3, "A")),
                List.of(new Serializer.Edge(0, 1), new Serializer.Edge(0, 2),
                        new Serializer.Edge(1, 3), new Serializer.Edge(2, 3)), List.of("input"));
        byte[] graphBytes = Serializer.task(graph);
        Serializer.TaskData decoded = Serializer.readTask(graphBytes);
        check(decoded.stages.size() == 4 && decoded.stages.get(3).type.equals("A")
                && decoded.edges.size() == 4 && decoded.edges.get(3).to == 3
                && decoded.input.equals(List.of("input")), "Grafo");
        System.out.println("OK: serialização de strings, credenciais e grafo");
        try (ServerSocket listener = new ServerSocket(0)) {
            Throwable[] errors = new Throwable[3];
            Thread server = new Thread(() -> {
                try (TaggedConnection c = new TaggedConnection(listener.accept())) {
                    Frame a = c.receive(), b = c.receive();
                    Frame slow = a.type == Protocol.SUBMIT_TASK ? a : b;
                    Frame fast = a.type == Protocol.GET_TOKENS ? a : b;
                    check(slow.type == Protocol.SUBMIT_TASK && fast.type == Protocol.GET_TOKENS, "Pedidos");
                    check(slow.requestId != fast.requestId, "IDs distintos");
                    check(Serializer.readTask(slow.payload).stages.size() == 4, "Grafo recebido");
                    c.send(new Frame(slow.requestId, Protocol.TASK_BLOCKED, Serializer.empty()));
                    c.send(new Frame(fast.requestId, Protocol.TOKENS_STATE, Serializer.empty()));
                    // A tarefa lenta só acaba após o cliente receber a resposta rápida.
                    Frame next = c.receive();
                    check(next.type == Protocol.GET_TASKS, "Pedido após resposta rápida");
                    c.send(new Frame(next.requestId, Protocol.TASKS_STATE, Serializer.empty()));
                    c.send(new Frame(slow.requestId, Protocol.TASK_RESUMED, Serializer.empty()));
                    c.send(new Frame(slow.requestId, Protocol.TASK_RESULT, Serializer.strings(List.of("resultado"))));
                    // Fechar sem responder ao último pedido.
                    c.receive();
                } catch (Throwable t) { errors[0] = t; }
            });
            server.start();
            try (Demultiplexer d = new Demultiplexer(new TaggedConnection(new Socket("127.0.0.1", listener.getLocalPort())))) {
                Thread slow = new Thread(() -> {
                    try {
                        Frame r = d.request(Protocol.SUBMIT_TASK, graphBytes);
                        check(r.type == Protocol.TASK_RESULT && Serializer.readStrings(r.payload).equals(List.of("resultado")), "Resultado");
                    } catch (Throwable t) { errors[1] = t; }
                });
                Thread fast = new Thread(() -> {
                    try {
                        check(d.request(Protocol.GET_TOKENS, Serializer.empty()).type == Protocol.TOKENS_STATE, "Tokens");
                        check(d.request(Protocol.GET_TASKS, Serializer.empty()).type == Protocol.TASKS_STATE, "Tarefas");
                    } catch (Throwable t) { errors[2] = t; }
                });
                slow.start(); fast.start();
                slow.join(5000); fast.join(5000);
                check(!slow.isAlive() && !fast.isAlive(), "Timeout nos pedidos");
                for (Throwable error : errors) if (error != null) throw new AssertionError(error);
                Frame blocked = d.takeNotification(), resumed = d.takeNotification();
                check(blocked.type == Protocol.TASK_BLOCKED && resumed.type == Protocol.TASK_RESUMED && blocked.requestId == resumed.requestId, "Notificações");
                System.out.println("OK: pedidos concorrentes, respostas fora de ordem e notificações");
                try {
                    d.request(Protocol.GET_TASKS, Serializer.empty());
                    throw new AssertionError("Esperava falha de ligação");
                } catch (IOException expected) { System.out.println("OK: pedido pendente acordado ao fechar socket"); }
            }
            server.join(5000);
            check(!server.isAlive() && errors[0] == null, "Servidor simulado");
        }
    }
}
