package common;

import java.io.*;
import java.util.ArrayList;
import java.util.List;

public final class Serializer {
    private Serializer() {}
    public static byte[] empty() { return new byte[0]; }

    public static byte[] strings(List<String> values) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(values.size());
        for (String value : values) out.writeUTF(value);
        out.flush();
        return bytes.toByteArray();
    }

    public static List<String> readStrings(byte[] payload) throws IOException {
        DataInputStream in = input(payload);
        int count = in.readInt();
        // Cada writeUTF ocupa pelo menos dois bytes.
        if (count < 0 || count > in.available() / 2) throw new IOException("Contagem inválida");
        List<String> values = new ArrayList<>();
        for (int i = 0; i < count; i++) values.add(in.readUTF());
        requireEnd(in);
        return values;
    }

    public static byte[] credentials(String username, String password, String institution) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeUTF(username);
        out.writeUTF(password);
        out.writeUTF(institution);
        out.flush();
        return bytes.toByteArray();
    }

    public static String[] readCredentials(byte[] payload) throws IOException {
        DataInputStream in = input(payload);
        String[] result = {in.readUTF(), in.readUTF(), in.readUTF()};
        requireEnd(in);
        return result;
    }

    public static byte[] text(String value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeUTF(value);
        out.flush();
        return bytes.toByteArray();
    }

    public static String readText(byte[] payload) throws IOException {
        DataInputStream in = input(payload);
        String value = in.readUTF();
        requireEnd(in);
        return value;
    }

    // Representação de transporte, sem lógica de execução ou validação de DAG.
    public static final class Stage {
        public final int id;
        public final String type;
        public Stage(int id, String type) { this.id = id; this.type = type; }
    }

    public static final class Edge {
        public final int from, to;
        public Edge(int from, int to) { this.from = from; this.to = to; }
    }

    public static final class TaskData {
        public final List<Stage> stages;
        public final List<Edge> edges;
        public final List<String> input;
        public TaskData(List<Stage> stages, List<Edge> edges, List<String> input) {
            this.stages = stages; this.edges = edges; this.input = input;
        }
    }

    public static byte[] task(TaskData task) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(task.stages.size());
        for (Stage stage : task.stages) { out.writeInt(stage.id); out.writeUTF(stage.type); }
        out.writeInt(task.edges.size());
        for (Edge edge : task.edges) { out.writeInt(edge.from); out.writeInt(edge.to); }
        out.writeInt(task.input.size());
        for (String value : task.input) out.writeUTF(value);
        out.flush();
        return bytes.toByteArray();
    }

    public static TaskData readTask(byte[] payload) throws IOException {
        DataInputStream in = input(payload);
        int n = in.readInt();
        if (n < 0 || n > in.available() / 6) throw new IOException("Número de etapas inválido");
        List<Stage> stages = new ArrayList<>();
        for (int i = 0; i < n; i++) stages.add(new Stage(in.readInt(), in.readUTF()));
        int m = in.readInt();
        if (m < 0 || m > in.available() / 8) throw new IOException("Número de ligações inválido");
        List<Edge> edges = new ArrayList<>();
        for (int i = 0; i < m; i++) edges.add(new Edge(in.readInt(), in.readInt()));
        int k = in.readInt();
        if (k < 0 || k > in.available() / 2) throw new IOException("Número de inputs inválido");
        List<String> values = new ArrayList<>();
        for (int i = 0; i < k; i++) values.add(in.readUTF());
        requireEnd(in);
        return new TaskData(stages, edges, values);
    }

    public static DataInputStream input(byte[] payload) {
        return new DataInputStream(new ByteArrayInputStream(payload));
    }

    public static void requireEnd(DataInputStream in) throws IOException {
        if (in.read() != -1) throw new IOException("Dados adicionais inesperados");
    }
}
