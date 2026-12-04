package common;

public final class Frame {
    public final int requestId;
    public final int type;
    // O conteúdo pertence à mensagem: não deve ser alterado após a criação.
    public final byte[] payload;

    public Frame(int requestId, int type, byte[] payload) {
        if (requestId <= 0 || payload == null) throw new IllegalArgumentException("Frame inválida");
        this.requestId = requestId;
        this.type = type;
        this.payload = payload;
    }
}
