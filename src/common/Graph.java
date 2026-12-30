package common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Grafo de execução de uma tarefa. O identificador de cada etapa é a sua posição
 * na lista. Uma etapa só pode depender de etapas anteriores, o que garante que o
 * grafo é acíclico. A etapa 0 é a de entrada e a última é a de saída.
 */
public class Graph {

    public static class Step {
        public final String type;
        public final int[] deps;

        public Step(String type, int[] deps) {
            this.type = type;
            this.deps = deps;
        }
    }

    private final List<Step> steps = new ArrayList<>();

    /** Acrescenta uma etapa e devolve o seu identificador. */
    public int add(String type, int... deps) {
        steps.add(new Step(type, deps));
        return steps.size() - 1;
    }

    public int size() {
        return steps.size();
    }

    public Step step(int id) {
        return steps.get(id);
    }

    public int exit() {
        return steps.size() - 1;
    }

    /** Para cada etapa, as etapas que recebem o seu output. */
    public List<List<Integer>> successors() {
        List<List<Integer>> successors = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++)
            successors.add(new ArrayList<>());
        for (int i = 0; i < steps.size(); i++)
            for (int dep : steps.get(i).deps)
                successors.get(dep).add(i);
        return successors;
    }

    /** Devolve null se o grafo é válido, ou a descrição do problema. */
    public String validate() {
        if (steps.isEmpty())
            return "grafo vazio";
        boolean[] hasSuccessor = new boolean[steps.size()];
        for (int i = 0; i < steps.size(); i++) {
            int[] deps = steps.get(i).deps;
            if (i > 0 && deps.length == 0)
                return "a etapa " + i + " não tem dependências: só pode haver uma etapa de entrada";
            for (int dep : deps) {
                if (dep < 0 || dep >= i)
                    return "a etapa " + i + " depende de uma etapa que não é anterior";
                hasSuccessor[dep] = true;
            }
        }
        for (int i = 0; i < steps.size() - 1; i++)
            if (!hasSuccessor[i])
                return "a etapa " + i + " não tem sucessores: só pode haver uma etapa de saída";
        return null;
    }

    public void serialize(DataOutputStream out) throws IOException {
        out.writeInt(steps.size());
        for (Step step : steps) {
            out.writeUTF(step.type);
            out.writeInt(step.deps.length);
            for (int dep : step.deps)
                out.writeInt(dep);
        }
    }

    public static Graph deserialize(DataInputStream in) throws IOException {
        Graph graph = new Graph();
        int n = in.readInt();
        for (int i = 0; i < n; i++) {
            String type = in.readUTF();
            int count = in.readInt();
            if (count < 0 || count > i)   // uma etapa só pode depender das anteriores
                throw new IOException("número de dependências inválido: " + count);
            int[] deps = new int[count];
            for (int j = 0; j < deps.length; j++)
                deps[j] = in.readInt();
            graph.add(type, deps);
        }
        return graph;
    }
}
