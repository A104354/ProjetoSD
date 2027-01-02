#!/usr/bin/env bash
# Executa as suites em JVMs distintas; uma falha não impede as seguintes.
# Uso: ./run-tests.sh [caminho/para/agent.jar]
set -u
cd "$(dirname "$0")"
mkdir -p out
javac -encoding UTF-8 -d out $(find src -name '*.java') || exit 1
result=0
for suite in Fase1Test SistemaTest MensagensTest CriticalTest; do
    printf '\n===== %s =====\n' "$suite"
    java -Dfile.encoding=UTF-8 -ea -Xmx256m -cp out "test.$suite" || result=1
done
printf '\n===== Benchmark --smoke =====\n'
java -Dfile.encoding=UTF-8 -ea -Xmx512m -cp out test.Benchmark --smoke || result=1
if [ "$#" -gt 0 ]; then
    printf '\n===== AgenteRealTest =====\n'
    java -Dfile.encoding=UTF-8 -ea -Xmx512m -cp out test.AgenteRealTest "$1" || result=1
else
    printf '\nAgenteRealTest: OMITIDO (agent.jar não fornecido).\n'
fi
exit "$result"
