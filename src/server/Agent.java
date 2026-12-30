package server;

import java.util.Set;

/** Um agente registado. Os campos mutáveis são protegidos pelo lock do seu tipo. */
public class Agent {
    public final int id;
    public final AgentType type;
    public final String host;
    public final int port;
    public final int capacity;
    /** Tipos de agente na mesma máquina, se este agente é alcançado através de um relé; senão null. */
    public final Set<String> localTypes;

    int active;                 // conexões (threads) ainda vivas
    int busy = 0;               // RPCs em curso
    boolean removing = false;   // não arranca mais etapas
    Session removalSession;     // a quem responder quando a remoção terminar
    int removalTag;

    public Agent(int id, AgentType type, String host, int port, int capacity, Set<String> localTypes) {
        this.localTypes = localTypes;
        this.id = id;
        this.type = type;
        this.host = host;
        this.port = port;
        this.capacity = capacity;
        this.active = capacity;
    }
}
