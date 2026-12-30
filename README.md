# SD — Orquestração de Tarefas

**Parte deste código foi gerada com ajuda de IA.** O enunciado (pp. 1, 4–5) não considera
resolução válida o código gerado por IA para as primitivas e técnicas da disciplina; o grupo
tem de decidir o que reescreve e o que declara, e pode consultar os docentes.

## O que há aqui

| Pasta | Conteúdo | Origem |
|---|---|---|
| `src/common` | `TaggedConnection`, `Frame`, `Graph` e `Protocol` | grupo |
| `src/server` | servidor de coordenação | grupo, com limite de memória e suporte a relé acrescentados |
| `src/client` | biblioteca (`Client`, `Graph`, `Demultiplexer`) e interface (`ClientUI`) | acrescentado com IA |
| `src/relay` | relé (funcionalidade avançada) | versão anterior do grupo, adaptada |
| `src/test` | testes, benchmark e um agente de substituição | acrescentado com IA |

## Compilar e correr

    javac -d out $(find src -name '*.java')

    java -cp out server.Server 12345 1 20 50 admin     # porto, T, LC, LI, palavra-passe do admin
    java -jar agent.jar A 9001 2                       # agente dos docentes: tipo, porto, N
    java -cp out client.ClientUI localhost 12345       # escrever "help"
    java -cp out relay.Relay 9100 X:9002:2 Y:9003:1    # opcional: agentes X e Y na mesma máquina

Exemplo na interface:

    login admin admin
    addagent A localhost 9001 2
    register rui pw UMinho            (noutra janela, ou num novo arranque da interface)
    submit 1:A;2:A:1 ola mundo
    status

Testes:

    java -ea -cp out test.Fase1Test
    java -ea -cp out test.SistemaTest
    java -ea -cp out test.MensagensTest
    java -ea -cp out test.AgenteRealTest agent.jar     # agente dos docentes (não está no repositório)
    java -Xmx2g -cp out test.Benchmark

## Protocolo

Cada mensagem é `[int tag][byte tipo][grafo, só num SUBMIT][lista de Strings]`, escrita e lida
diretamente no stream com `DataOutputStream`/`DataInputStream` (sem `byte[]` intermédio).
A tag é escolhida pelo cliente e todas as respostas a um pedido trazem a mesma. Um `SUBMIT` pode
receber `BLOCKED` e `RESUMED` antes de `RESULT` ou `ERROR`. O grafo é: número de etapas; por etapa,
identificador, tipo e lista de dependências.

Como não há campo de tamanho, cada mensagem é validada antes de ser escrita (Strings até 65535
bytes) e quem lê limita o número de elementos e o tamanho total.

## Desenho do servidor

- Utilizadores e instituições (`TokenManager`): lock de leitura-escrita, para os logins não esperarem
  uns pelos outros. Cada `Institution` tem o seu lock para os tokens e as etapas bloqueadas.
- Cliente que se desliga: as tarefas são canceladas e as etapas bloqueadas delas são retiradas.
- Por cliente: a thread da `Session` lê e trata pedidos; a thread do `Outbox` é a única que escreve
  no socket.
- Por ligação a agente: um `Worker` com a sua própria condição. Etapa nova acorda uma só thread.
- Por instituição: um lock para os consumos e as etapas bloqueadas.
- Cliente lento: com mais de 4 MB pendentes o servidor deixa de ler os pedidos dele; com mais de
  32 MB desliga-o.
- Relé: o `Worker` de um agente "via relé" envia uma cadeia de etapas (`Job.chain`) e recebe só o
  output final.

## Por confirmar

1. Agente dos docentes: testado (`test.AgenteRealTest`). Responde `String->tipo` a cada String e
   serve no máximo N ligações: não registar o mesmo agente duas vezes, nem direto e por relé.
2. `BufferedInputStream`/`BufferedOutputStream` aparecem na demo "Dispatching" das teóricas; o
   resto das APIs vem dos guiões. Confirmar com os guiões mais recentes.
3. Relatório (6 páginas): por escrever.

## Perguntas para a apresentação

1. Porque é que o `Demultiplexer` tem uma condição por tag?
2. Porque é que o `Outbox.send` nunca bloqueia, e o que acontece quando o cliente não lê?
3. Em `Job.chain`, que condições tem uma etapa de cumprir para entrar na cadeia?
4. Porque é que `blocked()` é chamado com o lock da instituição adquirido?
5. Porque é que uma etapa repetida após falha de um agente não volta a consumir tokens?

Respostas: (1) para cada resposta acordar só a thread a quem se destina. (2) quem produz resultados
são threads de agentes, que não podem ficar presas num cliente; o pendente cresce até ao limite e a
ligação é fechada. (3) a anterior tem uma única sucessora, ela depende só da anterior, o tipo é local
ao relé e há tokens. (4) para uma nova janela não poder retomar a etapa antes de o bloqueio ter sido
contado e avisado. (5) a repetição vai direta à fila do agente (`dispatch`), sem passar por `request`.

6. Porque é que os utilizadores têm um lock de leitura-escrita e cada instituição um lock normal?

Resposta: (6) o mapa de utilizadores é quase só lido (logins), e várias leituras podem correr ao
mesmo tempo; na instituição quase todas as operações alteram o consumo, por isso não haveria ganho.
