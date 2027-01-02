package test;

import client.Client;
import client.ServiceException;

/** Registo, login, autenticação e muitas threads numa só ligação. */
public class Fase1Test {
    static final int PORT = 23456;

    interface Action {
        void run() throws Exception;
    }

    static void check(boolean condition, String what) {
        if (!condition)
            throw new AssertionError("FALHOU: " + what);
        System.out.println("ok: " + what);
    }

    static boolean fails(Action action) throws Exception {
        try {
            action.run();
            return false;
        } catch (ServiceException e) {
            return true;
        }
    }

    public static void main(String[] args) throws Exception {
        TestDeadline.start(60, "Fase1Test");
        SistemaTest.startServer(PORT, 1, 100, 100, "segredo");
        try (Client c = new Client("localhost", PORT)) {
            check(fails(() -> c.status()), "Falha: pedido sem autenticação é recusado");
            c.register("ana", "pw1", "UMinho");
            check(c.status().get(0).startsWith("cliente 0/100"), "Sucesso: registo autentica e permite consultar estado");
            check(fails(() -> c.login("ana", "pw1")), "Falha: ligação já autenticada não pode voltar a autenticar");
        }
        try (Client c = new Client("localhost", PORT)) {
            check(fails(() -> c.register("ana", "x", "UMinho")), "Falha: registo repetido é recusado");
            check(fails(() -> c.register("admin", "x", "UMinho")), "Falha: não se pode registar o nome do administrador");
            check(fails(() -> c.login("ana", "errada")), "Falha: palavra-passe errada é recusada");
            c.login("ana", "pw1");
            check(c.status().get(0).startsWith("cliente 0/100"), "Sucesso: login após credenciais erradas");
        }
        // Sucesso: consultas concorrentes; Falha: pedidos de administrador por utilizador normal.
        int threads = 50, rounds = 200;
        boolean[] good = new boolean[threads];
        try (Client c = new Client("localhost", PORT)) {
            c.login("ana", "pw1");
            Thread[] ts = new Thread[threads];
            for (int i = 0; i < threads; i++) {
                int id = i;
                ts[i] = new Thread(() -> {
                    try {
                        boolean ok = true;
                        for (int r = 0; r < rounds; r++) {
                            if ((id + r) % 2 == 0)
                                ok &= c.status().get(0).startsWith("cliente ");
                            else
                                ok &= fails(() -> c.newClientWindow("ana"));
                        }
                        good[id] = ok;
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                });
                ts[i].start();
            }
            for (Thread t : ts)
                t.join(15000);
            for (Thread t : ts)
                check(!t.isAlive(), "thread terminou dentro do prazo");
        }
        boolean all = true;
        for (boolean g : good)
            all &= g;
        check(all, threads + " threads x " + rounds + " pedidos na mesma conexão recebem as respostas certas");

        // Sucesso: ligação nova continua a funcionar após fechar outra.
        try (Client fresh = new Client("localhost", PORT)) {
            fresh.login("ana", "pw1");
            check(fresh.status().get(0).startsWith("cliente "), "Sucesso: ligação nova utilizável");
        }
        Client closed = new Client("localhost", PORT);
        closed.close();
        boolean threw = false;
        try {
            closed.login("ana", "pw1");
        } catch (java.io.IOException e) {
            threw = true;
        }
        check(threw, "Falha: pedido numa conexão fechada dá IOException");
        System.out.println("TODOS OS TESTES PASSARAM");
        System.exit(0);
    }
}
