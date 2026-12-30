package common;

/** Tipos de mensagem do protocolo cliente-servidor. */
public class Msg {
    // pedidos (cliente -> servidor)
    public static final byte REGISTER = 1;      // nome, palavra-passe, instituição
    public static final byte LOGIN = 2;         // nome, palavra-passe
    public static final byte SUBMIT = 3;        // grafo, seguido da sequência de Strings de input
    public static final byte STATUS = 4;        // sem conteúdo
    public static final byte ADD_AGENT = 5;     // tipo, endereço, porto, capacidade   (só administrador)
    public static final byte REMOVE_AGENT = 6;  // identificador do agente             (só administrador)
    public static final byte NEW_WINDOW = 7;    // "cliente" ou "instituicao", nome    (só administrador)
    public static final byte ADD_RELAY = 8;     // endereço, porto do relé             (só administrador)

    // respostas (servidor -> cliente), sempre com a tag do pedido
    public static final byte OK = 20;           // sequência de Strings (pode ser vazia)
    public static final byte ERROR = 21;        // mensagem de erro
    public static final byte RESULT = 22;       // output da tarefa
    public static final byte BLOCKED = 23;      // a tarefa ficou bloqueada por falta de tokens
    public static final byte RESUMED = 24;      // a tarefa retomou a execução

    public static final String WINDOW_CLIENT = "cliente";
    public static final String WINDOW_INSTITUTION = "instituicao";
}
