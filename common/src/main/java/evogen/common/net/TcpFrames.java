package evogen.common.net;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

public final class TcpFrames {
    public static final int MAX_FRAME = 4096;

    public record Frame(int type, byte[] payload) {}

    private TcpFrames() {}

    public static void write(DataOutputStream out, int type, byte[] payload, int len) throws IOException {
        int length = len + 1;
        if (len < 0 || length > MAX_FRAME) throw new IOException("bad frame length: " + length);
        synchronized (out) {
            out.writeShort(length);
            out.writeByte(type);
            out.write(payload, 0, len);
            out.flush();
        }
    }

    public static Frame read(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        if (length < 1 || length > MAX_FRAME) throw new IOException("bad frame length: " + length);
        int type = in.readUnsignedByte();
        byte[] payload = new byte[length - 1];
        in.readFully(payload);
        return new Frame(type, payload);
    }
}
