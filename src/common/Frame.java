package common;

import java.util.List;

/*
 * Uma mensagem: tag do pedido, tipo e conteúdo. O conteúdo é sempre uma lista de Strings;
 * um SUBMIT leva também o grafo.
 */
public class Frame {
	public final int tag;
	public final byte type;
	public final Graph graph; // só num SUBMIT; senão null
	public final List<String> args;

	public Frame(int tag, byte type, Graph graph, List<String> args) {
		this.tag = tag;
		this.type = type;
		this.graph = graph;
		this.args = args;
	}

	public Frame(int tag, byte type, List<String> args) {
		this(tag, type, null, args);
	}

	/* Tamanho aproximado, em caracteres, para limitar o que fica em fila. */
	public long size() {
		long size = 16;
		for (String s : args)
			size += s.length() + 2;
		return size;
	}
}
