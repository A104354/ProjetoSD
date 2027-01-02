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

## Suite adaptada — sucesso e falha

Compilar (Java 21) e executar todos os testes funcionais, regressões e o smoke test do benchmark:

    ./run-tests.sh
    ./run-tests.sh /caminho/para/agent.jar     # inclui o agente dos docentes, se disponível

Ou executar isoladamente os casos críticos:

    javac -encoding UTF-8 -d out $(find src -name '*.java')
    java -ea -Xmx256m -cp out test.CriticalTest
    java -ea -Xmx512m -cp out test.Benchmark --smoke

`CriticalTest` executa cinco casos independentes, continua depois de uma assertion falhar
e devolve código de saída 1 se houver uma regressão. O servidor **não foi alterado**.
`ServerProbe` cria as mesmas classes do servidor em memória, em portos dinâmicos,
e lê a fila `Institution.blocked` sob os locks correspondentes. A inspeção usa reflexão
apenas no teste; conta etapas, tarefas distintas, caracteres dos inputs e tarefas canceladas.
A medida não corresponde ao heap total nem prova que toda a memória da JVM foi libertada.
A interface STATUS complementa a inspeção para detetar tarefas pendentes na sessão.

A carga usa 2500 tentativas, uma ligação, sem criar uma thread por tarefa, com um payload
ASCII de 8192 caracteres mais o identificador por tarefa. O orçamento **de teste** é de
512 etapas bloqueadas por instituição e 8 Mi caracteres retidos (não são limites do enunciado).
A política aceite por este teste é rejeição explícita ou fecho da ligação em sobrecarga,
seguida de limpeza das referências sem precisar de abrir uma nova janela. Os limites podem
ser ajustados com `-Dtest.maxBlocked=512 -Dtest.maxBlockedChars=8388608`. Timeouts não são
tratados como sucesso: se não houver resposta, o caso falha. Uma política diferente, por
exemplo expiração assíncrona de tarefas, exige adaptar a expectativa do teste.

O agente de substituição limitado aceita uma ligação por slot e deixa as excedentes
no backlog TCP. O teste de duplicados aceita rejeição ou substituição limpa; exige um
único agente ativo, oito resultados corretos, zero tarefas pendentes e zero etapas na fila.
Leitura TCP: timeout de 5 s; watchdog global: 90 s para CriticalTest (e limites por suite).

Resultado observado sobre o servidor original: Fase1Test, SistemaTest, MensagensTest e
Benchmark --smoke passam. CriticalTest: 2/5 passam; os três restantes confirmam ausência
de controlo de admissão, retenção após desconexão e bloqueio após registo duplicado.
O agent.jar não estava no arquivo; AgenteRealTest foi adaptado e compilado, mas não executado.
O benchmark completo continua disponível, mas não foi executado nesta revisão.
