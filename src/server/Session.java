package server;

import common.Frame;
import common.Msg;
import common.TaggedConnection;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Um cliente ligado. Tem duas threads: a leitora recebe e trata os pedidos;
 * a escritora é a única que escreve no socket, tirando frames da fila de saída.
 * As outras threads do servidor respondem a este cliente só através da fila.
 */
public class Session {
    private static final long MAX_PENDING_BYTES = 16 * 1024 * 1024;

    private final TaggedConnection conn;
    private final OutQueue out = new OutQueue(MAX_PENDING_BYTES);
    private final Coordinator coordinator;
    private User user = null;

    public Session(TaggedConnection conn, Coordinator coordinator) {
        this.conn = conn;
        this.coordinator = coordinator;
    }

    public void start() {
        new Thread(this::readLoop).start();
        new Thread(this::writeLoop).start();
    }

    private void readLoop() {
        try {
            while (true) {
                Frame frame = conn.receive();
                try {
                    handle(frame);
                } catch (RuntimeException e) {
                    error(frame.tag, "pedido mal formado");
                }
            }
        } catch (IOException e) {
        } finally {
            close();
            coordinator.cancel(this);
        }
    }

    private void writeLoop() {
        try {
            Frame frame;
            while ((frame = out.take()) != null)
                conn.send(frame);
        } catch (IOException | InterruptedException e) {
        } finally {
            close();
        }
    }

    public void reply(int tag, byte type, List<String> strings) {
        if (!out.put(new Frame(tag, type, strings)))
            close();
    }

    private void error(int tag, String message) {
        reply(tag, Msg.ERROR, List.of(message));
    }

    private void ok(int tag, String... strings) {
        reply(tag, Msg.OK, List.of(strings));
    }

    private void handle(Frame frame) {
        int tag = frame.tag;
        if (frame.type == Msg.REGISTER || frame.type == Msg.LOGIN) {
            List<String> args = frame.strings;
            User found = frame.type == Msg.REGISTER
                    ? coordinator.users.register(args.get(0), args.get(1), args.get(2))
                    : coordinator.users.login(args.get(0), args.get(1));
            if (found == null) {
                error(tag, frame.type == Msg.REGISTER ? "nome de utilizador já existe" : "credenciais inválidas");
            } else {
                user = found;
                ok(tag);
            }
            return;
        }
        if (user == null) {
            error(tag, "não autenticado");
            return;
        }
        switch (frame.type) {
            case Msg.SUBMIT -> coordinator.submit(this, tag, user, frame.graph, frame.strings);
            case Msg.STATUS -> reply(tag, Msg.OK, coordinator.status(user));
            case Msg.ADD_AGENT, Msg.ADD_RELAY, Msg.REMOVE_AGENT, Msg.NEW_WINDOW -> {
                if (user.admin && (frame.type == Msg.ADD_AGENT || frame.type == Msg.ADD_RELAY))
                    // ligar pode demorar: não prende os outros pedidos desta conexão
                    new Thread(() -> {
                        try {
                            handleAdmin(frame);
                        } catch (RuntimeException e) {
                            error(frame.tag, "pedido mal formado");
                        }
                    }).start();
                else if (user.admin)
                    handleAdmin(frame);
                else
                    error(tag, "operação reservada ao administrador");
            }
            default -> error(tag, "pedido desconhecido");
        }
    }

    private void handleAdmin(Frame frame) {
        int tag = frame.tag;
        List<String> args = frame.strings;
        switch (frame.type) {
            case Msg.ADD_AGENT -> {
                int capacity = Integer.parseInt(args.get(3));
                if (capacity < 1) {
                    error(tag, "a capacidade tem de ser pelo menos 1");
                    return;
                }
                try {
                    int id = coordinator.agents.add(args.get(0), args.get(1), Integer.parseInt(args.get(2)),
                            capacity, null);
                    ok(tag, String.valueOf(id));
                } catch (IOException e) {
                    error(tag, "não foi possível ligar ao agente: " + e.getMessage());
                }
            }
            case Msg.ADD_RELAY -> {
                try {
                    List<String> ids = new ArrayList<>();
                    for (int id : coordinator.agents.addRelay(args.get(0), Integer.parseInt(args.get(1))))
                        ids.add(String.valueOf(id));
                    reply(tag, Msg.OK, ids);
                } catch (IOException e) {
                    error(tag, "não foi possível ligar ao relé: " + e.getMessage());
                }
            }
            case Msg.REMOVE_AGENT -> {
                // em caso de sucesso, o OK é enviado mais tarde, quando o agente ficar livre
                if (!coordinator.agents.remove(Integer.parseInt(args.get(0)), this, tag))
                    error(tag, "agente inexistente ou já a ser removido");
            }
            default -> {
                if (coordinator.newWindow(args.get(0), args.get(1)))
                    ok(tag);
                else
                    error(tag, "cliente ou instituição inexistente");
            }
        }
    }
    
    public void close() {
        out.close();
        try {
            conn.close();
        } catch (IOException e) {
            // já estava fechado
        }
    }
}
