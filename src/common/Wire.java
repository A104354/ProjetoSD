package common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Serialização de sequências de Strings: um inteiro com o número, seguido das Strings. */
public class Wire {

    public static void writeStrings(DataOutputStream out, List<String> strings) throws IOException {
        out.writeInt(strings.size());
        for (String s : strings)
            out.writeUTF(s);
    }

    public static List<String> readStrings(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0)
            throw new IOException("número de Strings inválido: " + n);
        List<String> strings = new ArrayList<>();
        for (int i = 0; i < n; i++)
            strings.add(in.readUTF());
        return strings;
    }
}
