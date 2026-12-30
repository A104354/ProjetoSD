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
        SistemaTest.startServer(PORT, 1, 100, 100, "segredo");
        try (Client c = new Client("localhost", PORT)) {
            check(fails(() -> c.status()), "pedido sem autenticação é recusado");
            c.register("ana", "pw1", "UMinho");
            check(true, "registo de utilizador novo");
        }
        try (Client c = new Client("localhost", PORT)) {
            check(fails(() -> c.register("ana", "x", "UMinho")), "registo repetido é recusado");
            check(fails(() -> c.register("admin", "x", "UMinho")), "não se pode registar o nome do administrador");
            check(fails(() -> c.login("ana", "errada")), "palavra-passe errada é recusada");
            c.login("ana", "pw1");
            check(true, "login");
        }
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
                t.join();
        }
        boolean all = true;
        for (boolean g : good)
            all &= g;
        check(all, threads + " threads x " + rounds + " pedidos na mesma conexão recebem as respostas certas");

        Client closed = new Client("localhost", PORT);
        closed.close();
        boolean threw = false;
        try {
            closed.login("ana", "pw1");
        } catch (java.io.IOException e) {
            threw = true;
        }
        check(threw, "pedido numa conexão fechada dá IOException");
        System.out.println("TODOS OS TESTES PASSARAM");
        System.exit(0);
    }
}
