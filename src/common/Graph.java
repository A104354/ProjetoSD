package common;

import java.io.*;
import java.util.*;

/*
 * Grafo de uma tarefa: número de etapas e, por cada uma, identificador, tipo e lista de
 * identificadores de que depende. Quem valida o grafo é o servidor (Job.build).
 */
public class Graph {
	public static class Stage {
		public final String id, type;
		public final List<String> deps;

		Stage(String id, String type, List<String> deps) {
			this.id = id;
			this.type = type;
			this.deps = deps;
		}
	}

	private static final int MAX_STAGES = 10_000;

	private final List<Stage> stages = new ArrayList<>();

	public Graph add(String id, String type, String... deps) {
		stages.add(new Stage(id, type, List.of(deps)));
		return this;
	}

	public List<Stage> stages() {
		return stages;
	}

	void check() throws IOException {
		if (stages.size() > MAX_STAGES)
			throw new IOException("Grafo demasiado grande");
		for (Stage s : stages) {
			Protocol.check(s.id);
			Protocol.check(s.type);
			Protocol.check(s.deps);
		}
	}

	void write(DataOutputStream out) throws IOException {
		out.writeInt(stages.size());
		for (Stage s : stages) {
			out.writeUTF(s.id);
			out.writeUTF(s.type);
			Protocol.writeList(out, s.deps);
		}
	}

	static Graph read(DataInputStream in) throws IOException {
		int n = in.readInt();
		if (n < 0 || n > MAX_STAGES)
			throw new IOException("Grafo inválido");
		Graph g = new Graph();
		for (int i = 0; i < n; i++) {
			String id = in.readUTF(), type = in.readUTF();
			g.stages.add(new Stage(id, type, Protocol.readList(in)));
		}
		return g;
	}
}
