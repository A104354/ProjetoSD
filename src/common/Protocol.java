package common;

import java.io.*;
import java.util.*;

public final class Protocol {
	/* pedidos */
	public static final byte REGISTER = 1, LOGIN = 2, SUBMIT = 3, STATUS = 4,
			ADD_AGENT = 5, REMOVE_AGENT = 6, NEW_WINDOW_USER = 7, NEW_WINDOW_INST = 8,
			ADD_RELAY = 9;
	/* respostas */
	public static final byte OK = 0, ERROR = 1, RESULT = 2, BLOCKED = 3, RESUMED = 4;

	public interface Body {
		void write(DataOutputStream out) throws IOException;
	}

	public static byte[] message(byte type, Body body) {
		try {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			DataOutputStream out = new DataOutputStream(bytes);
			out.writeByte(type);
			body.write(out);
			out.flush();
			return bytes.toByteArray();
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	public static void writeList(DataOutputStream out, List<String> list) throws IOException {
		out.writeInt(list.size());
		for (String s : list)
			out.writeUTF(s);
	}

	public static List<String> readList(DataInputStream in) throws IOException {
		int n = in.readInt();
		if (n < 0)
			throw new IOException("Lista inválida");
		List<String> list = new ArrayList<>();
		for (int i = 0; i < n; i++)
			list.add(in.readUTF());
		return list;
	}
}
