package test;

import common.*;
import java.io.IOException;
import java.lang.reflect.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;

/** Fixture: usa as mesmas Session, TokenManager e AgentManager do Server.
 * Reflexão apenas nos testes para contar referências reais, sem depender do GC. */
final class ServerProbe implements AutoCloseable {
    private final ServerSocket listener = new ServerSocket(0);
    private final Object accounts, agents;
    private final Map<Integer, Thread> sessions = new ConcurrentHashMap<>();
    private volatile Throwable failure;

    ServerProbe(int t, int lc, int li) throws Exception {
        accounts = construct("server.TokenManager", new Class<?>[]{int.class, int.class, int.class}, t, lc, li);
        agents = construct("server.AgentManager", new Class<?>[]{});
        Constructor<?> session = Class.forName("server.Session").getDeclaredConstructor(
                Socket.class, accounts.getClass(), agents.getClass(), String.class);
        session.setAccessible(true);
        Thread acceptor = new Thread(() -> {
            try {
                while (!listener.isClosed()) {
                    Socket s = listener.accept();
                    Thread thread = new Thread((Runnable) session.newInstance(s, accounts, agents, "segredo"));
                    sessions.put(s.getPort(), thread);
                    thread.start();
                }
            } catch (Exception e) {
                if (!listener.isClosed()) failure = e;
            }
        }, "test-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    Peer peer() throws IOException { return new Peer(listener.getLocalPort()); }
    void awaitClosed(Peer p) throws Exception {
        Thread thread = sessions.get(p.localPort);
        if (thread == null) throw new AssertionError("Sessão de teste não encontrada", failure);
        thread.join(5000);
        if (thread.isAlive()) throw new AssertionError("Session não terminou em 5 segundos");
    }

    record Retained(int stages, int jobs, long chars, int cancelled) {}
    Retained retained(String institution) throws Exception {
        Lock lock = (Lock) field(accounts, "l");
        Object inst;
        lock.lock();
        try { inst = ((Map<?, ?>) field(accounts, "institutions")).get(institution); }
        finally { lock.unlock(); }
        if (inst == null) throw new AssertionError("Instituição não encontrada: " + institution);
        Lock il = (Lock) field(inst, "l");
        il.lock();
        try {
            Collection<?> blocked = (Collection<?>) field(inst, "blocked");
            Set<Object> jobs = Collections.newSetFromMap(new IdentityHashMap<>());
            long chars = 0;
            int cancelled = 0;
            for (Object stage : blocked) {
                Method method = stage.getClass().getDeclaredMethod("job");
                method.setAccessible(true);
                Object job = method.invoke(stage);
                if (jobs.add(job)) {
                    Lock jl = (Lock) field(job, "l");
                    jl.lock();
                    try {
                        if ((boolean) field(job, "done")) cancelled++;
                        List<?> input = (List<?>) field(job, "jobInput");
                        if (input != null)
                            for (Object s : input) chars += ((String) s).length();
                    } finally { jl.unlock(); }
                }
            }
            return new Retained(blocked.size(), jobs.size(), chars, cancelled);
        } finally { il.unlock(); }
    }

    private static Object construct(String name, Class<?>[] types, Object... args) throws Exception {
        Constructor<?> c = Class.forName(name).getDeclaredConstructor(types);
        c.setAccessible(true);
        return c.newInstance(args);
    }
    private static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }
    public void close() throws IOException { listener.close(); }

    /** Cliente ao nível do protocolo: milhares de pedidos sem milhares de threads. */
    static final class Peer implements AutoCloseable {
        final int localPort;
        private final TaggedConnection conn;
        Peer(int port) throws IOException {
            Socket socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            socket.setSoTimeout(5000);
            localPort = socket.getLocalPort();
            conn = new TaggedConnection(socket);
        }
        void send(int tag, byte type, String... args) throws IOException {
            conn.send(new Frame(tag, type, List.of(args)));
        }
        void submit(int tag, String type, String input) throws IOException {
            conn.send(new Frame(tag, Protocol.SUBMIT, new Graph().add("1", type), List.of(input)));
        }
        Frame receive() throws IOException { return conn.receive(); }
        Frame expect(int tag, byte type) throws IOException {
            Frame f = receive();
            if (f.tag != tag || f.type != type)
                throw new AssertionError("Esperava tag=" + tag + ", tipo=" + type + "; recebi " + f.tag + "/" + f.type + " " + f.args);
            return f;
        }
        Frame request(int tag, byte type, String... args) throws IOException {
            send(tag, type, args);
            return expect(tag, Protocol.OK);
        }
        void register(String user, String inst) throws IOException { request(0, Protocol.REGISTER, user, "pw", inst); }
        void admin() throws IOException { request(0, Protocol.LOGIN, "admin", "segredo"); }
        public void close() throws IOException { conn.close(); }
    }
}
