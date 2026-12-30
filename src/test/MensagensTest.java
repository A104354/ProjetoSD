package test;

import client.Client;
import common.Graph;
import java.util.List;

/** Mensagens inválidas são recusadas sem estragar a ligação. */
public class MensagensTest {
    static final int PORT = 23459;

    public static void main(String[] args) throws Exception {
        SistemaTest.startServer(PORT, 1, 100, 100, "segredo");
        TestAgent.start("A", 24301, 0);
        Client admin = new Client("localhost", PORT);
        admin.login("admin", "segredo");
        admin.addAgent("A", "localhost", 24301, 1);
        Client ana = new Client("localhost", PORT);
        ana.register("ana", "pw", "UM");
        Graph g = new Graph().add("1", "A");
        boolean refused = false;
        try {
            ana.submit(g, List.of("ç".repeat(40_000)), null);   // 80 000 bytes em UTF
        } catch (java.io.UTFDataFormatException e) {
            refused = true;
        }
        SistemaTest.check(refused, "String grande demais é recusada antes de ser enviada");
        SistemaTest.check(ana.submit(g, List.of("ola"), null).equals(List.of("A(ola)")),
                "a ligação continua a funcionar depois");
        System.out.println("TODOS OS TESTES PASSARAM");
        System.exit(0);
    }
}
