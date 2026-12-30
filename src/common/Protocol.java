package common;

import java.io.*;
import java.util.*;

public final class Protocol {
	/* pedidos */
	public static final byte REGISTER = 1, LOGIN = 2, SUBMIT = 3, STATUS = 4,
			ADD_AGENT = 5, REMOVE_AGENT = 6, NEW_WINDOW_USER = 7, NEW_WINDOW_INST = 8,
			ADD_RELAY = 9;
	/* respostas: códigos diferentes dos pedidos, porque só um SUBMIT leva grafo */
	public static final byte OK = 20, ERROR = 21, RESULT = 22, BLOCKED = 23, RESUMED = 24;

	/* Limites do que se aceita ler: um par mal intencionado não pode esgotar a memória. */
	private static final int MAX_ITEMS = 100_000;
	private static final int MAX_CHARS = 16 * 1024 * 1024;

	public static void writeList(DataOutputStream out, List<String> list) throws IOException {
		out.writeInt(list.size());
		for (String s : list)
			out.writeUTF(s);
	}

	public static List<String> readList(DataInputStream in) throws IOException {
		int n = in.readInt();
		if (n < 0 || n > MAX_ITEMS)
			throw new IOException("Lista inválida");
		List<String> list = new ArrayList<>();
		long chars = 0;
		for (int i = 0; i < n; i++) {
			String s = in.readUTF();
			chars += s.length();
			if (chars > MAX_CHARS)
				throw new IOException("Mensagem demasiado grande");
			list.add(s);
		}
		return list;
	}

	/* writeUTF só aceita 65535 bytes. Verifica-se antes, para nunca deixar uma mensagem a meio. */
	static void check(String s) throws IOException {
		long bytes = 0;
		if (s.length() <= 65535 / 3)
			return; // cabe de certeza
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			bytes += c >= 0x0001 && c <= 0x007F ? 1 : c <= 0x07FF ? 2 : 3;
		}
		if (bytes > 65535)
			throw new UTFDataFormatException("String com mais de 65535 bytes");
	}

	static void check(List<String> list) throws IOException {
		long chars = 0;
		for (String s : list) {
			check(s);
			chars += s.length();
		}
		if (list.size() > MAX_ITEMS || chars > MAX_CHARS)
			throw new IOException("Mensagem demasiado grande");
	}
}
