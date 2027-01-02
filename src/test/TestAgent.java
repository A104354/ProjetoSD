package test;

import common.Protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;

/**
 * Agente de substituição, só para testes, enquanto não temos o programa "agent"
 * fornecido pelos docentes. Segue o enunciado: cada conexão trata RPCs sucessivos;
 * cada RPC é um inteiro com o número de Strings seguido das Strings.
 * Responde com uma String: tipo(input1,input2,...).
 */
public class TestAgent {

    /** Arranca um agente em background. delayMs simula o tempo de execução de cada etapa. */
    public static void start(String type, int port, long delayMs) throws IOException {
        ServerSocket serverSocket = new ServerSocket(port);
        Thread acceptor = new Thread(() -> {
            try {
                while (true) {
                    Socket socket = serverSocket.accept();
                    Thread t = new Thread(() -> serve(type, socket, delayMs));
                    t.setDaemon(true);
                    t.start();
                }
            } catch (IOException e) {
                // agente terminado
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
    }

    /** Agente com capacidade limitada: ligações TCP excedentes aguardam no backlog. */
    static ServerSocket startLimited(String type, int capacity, long delayMs) throws IOException {
        if (capacity < 1) throw new IllegalArgumentException("capacidade inválida");
        ServerSocket serverSocket = new ServerSocket(0);
        for (int i = 0; i < capacity; i++) {
            Thread worker = new Thread(() -> {
                try {
                    while (!serverSocket.isClosed())
                        serve(type, serverSocket.accept(), delayMs);
                } catch (IOException ignored) { }
            }, "agente-limitado-" + type + "-" + i);
            worker.setDaemon(true);
            worker.start();
        }
        return serverSocket;
    }

    private static void serve(String type, Socket socket, long delayMs) {
        try (socket) {
            DataInputStream in = new DataInputStream(socket.getInputStream());
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            while (true) {
                List<String> input = Protocol.readList(in);
                Thread.sleep(delayMs);
                // inputs grandes são devolvidos tal como vieram: uma String de writeUTF não pode passar de 64 KB
                int size = 0;
                for (String s : input)
                    size += s.length();
                Protocol.writeList(out, type.equals("ECHO") || size > 20_000 ? input
                        : List.of(type + "(" + String.join(",", input) + ")"));
                out.flush();
            }
        } catch (IOException | InterruptedException e) {
            // conexão fechada
        }
    }

    /** Argumentos: tipo, porto, [atraso em ms]. */
    public static void main(String[] args) throws Exception {
        start(args[0], Integer.parseInt(args[1]), args.length > 2 ? Long.parseLong(args[2]) : 0);
        System.out.println("Agente de teste do tipo " + args[0] + " no porto " + args[1]);
        Thread.currentThread().join();
    }
}
