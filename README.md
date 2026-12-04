# SD — Orquestração de Tarefas | Comunicação v1

**Protótipo de estudo gerado com IA, não constitui uma resolução de entrega.** O enunciado (pp. 1, 4–5) exige autoria dos membros do grupo e não considera código gerado por IA das primitivas fundamentais uma resolução válida. Reimplementa e valida estas técnicas a partir dos guiões; consulta os docentes antes de qualquer reutilização. Não foi feita uma comparação integral com o código dos guiões.

## 1. Objetivo e âmbito

Construir uma primeira infraestrutura independente do servidor real e dos agentes. O contrato pode ser alterado em conjunto com a pessoa responsável pelo servidor. Não é uma biblioteca cliente de domínio completa, nem implementa autenticação, tokens, execução de grafos, agentes, UI ou as filas de escrita do servidor real.

## 2. Organização

```text
src/
  common/
    Protocol.java          códigos e limites
    Frame.java             mensagem de transporte
    TaggedConnection.java  framing e acesso ao socket
    Serializer.java        codificação de payloads
  client/
    Demultiplexer.java     pedidos concorrentes e notificações
  test/
    CommunicationTest.java servidor simulado e testes
```

## 3. Abordagem escolhida e justificação

Contract first: definir antes do servidor a linguagem que os dois módulos partilham. Uma conexão TCP por cliente, com multiplexagem de pedidos. TCP é um fluxo ordenado de bytes, não uma sequência de mensagens. O comprimento explícito permite delimitar cada mensagem; o tipo identifica a operação; o ID permite respostas fora de ordem. Uma conexão por pedido violaria o enunciado; manter um lock durante o ciclo completo pedido/resposta impediria outros pedidos de progredir. A solução adapta os conceitos de TaggedConnection e Demultiplexer aos requisitos de notificações.

Separar framing, payload e demultiplexagem torna possível alterar a representação dos grafos sem alterar o transporte. DataInputStream/DataOutputStream evitam serialização automática de objetos. Usam-se threads, ReentrantLock e Condition, sem executors nem futures. A intenção é seguir a matéria dos guiões, mas a conformidade de todas as APIs deve ser verificada pelo grupo.

## 4. Contrato binário v1

Cada frame consiste em três inteiros de 32 bits big-endian, seguidos de bytes:

| Campo | Bytes | Regra |
|---|---:|---|
| requestId | 4 | inteiro positivo, único por conexão, não reutilizado |
| type | 4 | código de operação |
| length | 4 | comprimento do payload, não inclui o cabeçalho |
| payload | length | dados da operação |

Cabeçalho fixo de 12 bytes. Limite de payload proposto: 16 MiB, configurável no construtor de TaggedConnection. Ambos os lados devem acordar o limite. Um comprimento negativo ou superior ao limite é rejeitado antes da alocação. readFully lê todo o payload, mesmo quando o TCP o entrega em várias partes. A conexão deve ser encerrada perante erros de framing. Não existe negociação de versão.

Códigos:

| Pedido | Código | Payload proposto |
|---|---:|---|
| REGISTER | 1 | UTF username, UTF password, UTF instituição |
| LOGIN | 2 | mesmo formato de REGISTER |
| SUBMIT_TASK | 3 | grafo e input (ver abaixo) |
| GET_TASKS | 4 | vazio |
| GET_TOKENS | 5 | vazio |
| ADMIN_LOGIN | 6 | a acordar |
| ADD_AGENT | 7 | a acordar: tipo, endereço, porto, capacidade |
| REMOVE_AGENT | 8 | a acordar: identificador do agente |
| RESET_CLIENT_WINDOW | 9 | a acordar: identificador do cliente |
| RESET_INSTITUTION_WINDOW | 10 | a acordar: identificador da instituição |
| GET_SYSTEM_STATE | 11 | vazio |

| Resposta ou notificação | Código | Payload proposto |
|---|---:|---|
| SUCCESS | 100 | vazio |
| ERROR | 101 | UTF mensagem |
| TASK_RESULT | 102 | sequência de strings |
| TASK_BLOCKED | 103 | vazio, ID da submissão |
| TASK_RESUMED | 104 | vazio, ID da submissão |
| TASKS_STATE | 105 | a acordar |
| TOKENS_STATE | 106 | a acordar |
| SYSTEM_STATE | 107 | a acordar |

Os códigos são uma proposta, não uma imposição do enunciado. As consultas no mock têm payload vazio apenas para testar o transporte. Não confundir isso com o formato final das consultas. A representação da identidade do administrador e dos IDs persistentes depende dos colegas. Os métodos de transporte não validam a correspondência entre cada operação e o tipo de resposta; essa validação ficará na biblioteca de domínio.

UTF significa o formato modified UTF-8 de writeUTF/readUTF, com limite de 65 535 bytes codificados por string. Uma sequência de strings começa por int n, seguido de n strings UTF. O limite é compatível com o exemplo AgentClient.java fornecido, mas deverá ser revisto se o grupo precisar de strings individuais maiores. O protocolo de agentes é independente e não foi alterado.

### SUBMIT_TASK

- int n: número de etapas;
- n pares (int id, UTF tipo);
- int m: número de ligações;
- m pares (int origem, int destino);
- int k: número de strings de input, seguido de k strings UTF.

Exemplo: 0:A, 1:B, 2:C, 3:A; ligações 0→1, 0→2, 1→3, 2→3. A entrada e a saída são identificadas no DAG válido, não são transmitidas separadamente. A validação de IDs únicos, existência de extremos, ciclos, entrada/saída únicas e disponibilidade de tipos pertence ao servidor de orquestração. O Serializer só faz validação estrutural da codificação.

## 5. Como funciona o código

### TaggedConnection

Dois locks independentes: um para leitura e um para escrita. Cada envio escreve cabeçalho e payload no mesmo intervalo de exclusão mútua, evitando a mistura dos bytes de mensagens concorrentes. A leitura não impede uma escrita (TCP full duplex). O socket é fechado diretamente, sem adquirir o lock de escrita: assim, o fecho pode desbloquear I/O pendente. Um erro de I/O durante a escrita deve tornar a sessão inutilizável; o Demultiplexer encerra-a.

### Serializer

Os dados específicos de cada operação são escritos num ByteArrayOutputStream através de DataOutputStream. A operação inversa lê do array de bytes com DataInputStream. O mesmo código pode ser usado nos dois lados. Não se transmitem objetos Java automaticamente. O Frame transporta um array por referência: quem cria a mensagem não deve alterar o array depois.

### Demultiplexer

Uma única thread lê as respostas do socket. Cada thread que faz um pedido cria uma entrada Pending (com a sua Condition) num mapa protegido por um ReentrantLock, antes de enviar o pedido. Isto evita perder uma resposta rápida. O lock do mapa é libertado antes do envio, para que I/O bloqueante não impeça a thread leitora de distribuir respostas.

Ao receber a resposta final, a thread leitora encontra o Pending pelo requestId, guarda a resposta e chama signal na condição desse pedido. O await está dentro de um while: ao acordar é preciso voltar a verificar o estado. As respostas podem chegar em qualquer ordem. Uma condição por pedido evita acordar threads que não têm a sua resposta pronta, de acordo com o objetivo de reduzir contenção do enunciado. Ao fechar a ligação, todas as esperas são sinalizadas; uma resposta já recebida pode ainda ser devolvida.

Uma thread interrompida abandona a sua espera, mas isso não cancela uma tarefa no servidor. Respostas tardias sem entrada Pending são ignoradas; IDs não são reutilizados durante a sessão. Quando os IDs positivos se esgotam é necessária uma nova sessão.

As notificações entram numa fila distinta e não acordam como resposta final a thread que submeteu a tarefa. Uma thread da aplicação pode consumir essa fila através de takeNotification(). O limite experimental é 256 mensagens; se for ultrapassado, a sessão fecha em vez de bloquear a leitura ou descartar notificações silenciosamente. A futura UI precisa de consumir a fila regularmente. As notificações são associadas ao ID da submissão original; esta proposta não define notificações de tarefas de sessões anteriores.

## 6. Integração no servidor (por implementar)

Uma thread leitora por conexão aceita frames e encaminha pedidos, sem executar uma tarefa longa de forma síncrona no ciclo de leitura. O processamento concorrente produz respostas completas e coloca-as numa fila de saída específica da sessão. Uma thread escritora dedicada retira frames e envia-os pelo respetivo socket.

A fila de saída deve ter limite de memória (idealmente contabilizar bytes) e uma política não bloqueante para os produtores quando está cheia, por exemplo desligar o cliente lento. A implementação não deve manter locks de estado durante I/O, nem permitir que workers escrevam diretamente em sockets de clientes. Definir também a ordem de autenticação: a biblioteca não deve lançar operações protegidas antes de confirmar o login. Nada disto foi implementado no servidor simulado, que testa apenas o protocolo e a demultiplexagem.

## 7. Compilar e testar (Linux)

A partir da raiz desta pasta:

```sh
mkdir -p out
javac -encoding UTF-8 -d out $(find src -name '*.java')
timeout 15s java -cp out test.CommunicationTest
```

O servidor simulado usa localhost e um porto atribuído pelo sistema. Não é necessário iniciar os agentes nem o servidor do colega. Foi testado com OpenJDK 21. Resultados esperados:

```text
OK: serialização de strings, credenciais e grafo
OK: pedidos concorrentes, respostas fora de ordem e notificações
OK: pedido pendente acordado ao fechar socket
```

O teste recebe dois pedidos na mesma ligação, envia a notificação de bloqueio e responde ao pedido rápido. Só envia o resultado lento depois de receber um terceiro pedido, que só pode ser enviado depois da conclusão do pedido rápido. Isto demonstra que o pedido demorado não impede o progresso de outro. O teste ainda confirma a receção das notificações, a serialização do DAG e o desbloqueio de uma espera quando o servidor fecha o socket.

## 8. Limitações e próximos passos

- Confirmar o contrato com o colega e completar formatos de administração e consultas.
- Reimplementar as primitivas com base nas soluções próprias dos guiões e verificar as APIs permitidas.
- Construir biblioteca de domínio com registo, login, submissão e consultas; depois UI.
- Implementar fila de saída limitada no servidor e política de encerramento de sessões lentas.
- Testar cabeçalhos inválidos, mensagens truncadas, respostas duplicadas, interrupções, múltiplos clientes, grandes payloads e robustez a clientes lentos. O teste fornecido não é um benchmark de escalabilidade.
- Definir limites adicionais para pedidos em curso e memória total; o limite por frame não limita a memória total de uma sessão.
- Não existe TLS; credenciais são transmitidas sem cifragem, como num protótipo local TCP. Não utilizar em rede não confiável.

O código é deliberadamente uma experiência isolada de comunicação, não o projeto final.
