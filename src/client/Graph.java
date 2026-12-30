package client;

import common.Protocol;
import java.io.*;
import java.util.*;

/*
 * Grafo de uma tarefa, tal como o servidor o lê: número de etapas e, por cada uma,
 * identificador, tipo e lista de identificadores de que depende. É o servidor que valida.
 */
public class Graph {
	private record Stage(String id, String type, List<String> deps) {
	}

	private final List<Stage> stages = new ArrayList<>();

	public Graph add(String id, String type, String... deps) {
		stages.add(new Stage(id, type, List.of(deps)));
		return this;
	}

	void write(DataOutputStream out) throws IOException {
		out.writeInt(stages.size());
		for (Stage s : stages) {
			out.writeUTF(s.id());
			out.writeUTF(s.type());
			Protocol.writeList(out, s.deps());
		}
	}
}
