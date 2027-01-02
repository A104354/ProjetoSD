package test;

import client.Client;
import common.Graph;
import java.util.List;

/** Mensagens inválidas são recusadas sem estragar a ligação. */
public class MensagensTest {
    static final int PORT = 23459;

    public static void main(String[] args) throws Exception {
        TestDeadline.start(45, "MensagensTest");
        SistemaTest.startServer(PORT, 1, 100, 100, "segredo");
        TestAgent.start("A", 24301, 0);
        Client admin = new Client("localhost", PORT);
        admin.login("admin", "segredo");
        admin.addAgent("A", "localhost", 24301, 1);
        Client ana = new Client("localhost", PORT);
        ana.register("ana", "pw", "UM");
        Graph g = new Graph().add("1", "A");
        SistemaTest.check(ana.submit(g, List.of("olá", ""), null).equals(List.of("A(olá,)")),
                "Sucesso: mensagem válida, acentos e String vazia");
        boolean refused = false;
        try {
            ana.submit(g, List.of("ç".repeat(40_000)), null);   // 80 000 bytes em UTF
        } catch (java.io.UTFDataFormatException e) {
            refused = true;
        }
        SistemaTest.check(refused, "Falha: String grande demais é recusada antes de ser enviada");
        SistemaTest.check(ana.submit(g, List.of("ola"), null).equals(List.of("A(ola)")),
                "Sucesso: a ligação continua a funcionar depois");
        // Falha: tipo de operação desconhecido; Sucesso: a sessão mantém-se válida.
        try (common.TaggedConnection raw = new common.TaggedConnection(new java.net.Socket("localhost", PORT))) {
            raw.send(new common.Frame(1, common.Protocol.LOGIN, List.of("ana", "pw")));
            common.Frame f = raw.receive();
            SistemaTest.check(f.tag == 1 && f.type == common.Protocol.OK, "Sucesso: login pelo protocolo");
            raw.send(new common.Frame(2, (byte) 99, List.of()));
            f = raw.receive();
            SistemaTest.check(f.tag == 2 && f.type == common.Protocol.ERROR && !f.args.isEmpty(),
                    "Falha: operação desconhecida devolve ERROR na tag correta");
            raw.send(new common.Frame(3, common.Protocol.STATUS, List.of()));
            f = raw.receive();
            SistemaTest.check(f.tag == 3 && f.type == common.Protocol.OK && f.args.get(0).startsWith("cliente "),
                    "Sucesso: estado após erro de protocolo lógico");
        }
        admin.close(); ana.close();
        System.out.println("TODOS OS TESTES PASSARAM");
        System.exit(0);
    }
}
