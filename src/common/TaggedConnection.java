package common;

import java.io.*;
import java.net.Socket;
import java.util.concurrent.locks.ReentrantLock;

public final class TaggedConnection implements AutoCloseable {
    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final ReentrantLock readLock = new ReentrantLock();
    private final ReentrantLock writeLock = new ReentrantLock();
    private final int maxPayload;

    public TaggedConnection(Socket socket) throws IOException {
        this(socket, Protocol.MAX_PAYLOAD);
    }

    public TaggedConnection(Socket socket, int maxPayload) throws IOException {
        if (maxPayload < 0) throw new IllegalArgumentException("Limite inválido");
        this.socket = socket;
        this.maxPayload = maxPayload;
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    public void send(Frame frame) throws IOException {
        if (frame.payload.length > maxPayload) throw new IOException("Payload demasiado grande");
        writeLock.lock();
        try {
            out.writeInt(frame.requestId);
            out.writeInt(frame.type);
            out.writeInt(frame.payload.length);
            out.write(frame.payload);
            out.flush();
        } finally { writeLock.unlock(); }
    }

    public Frame receive() throws IOException {
        readLock.lock();
        try {
            int id = in.readInt();
            int type = in.readInt();
            int length = in.readInt();
            if (id <= 0 || length < 0 || length > maxPayload)
                throw new IOException("Cabeçalho inválido");
            byte[] data = new byte[length];
            in.readFully(data);
            return new Frame(id, type, data);
        } finally { readLock.unlock(); }
    }

    public void close() throws IOException { socket.close(); }
}
