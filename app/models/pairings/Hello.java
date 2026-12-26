package models.pairings;

import constants.transport.TransportConstants;
import models.platforms.Platform;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HexFormat;

/// What a device tells the hub when it joins. The id stays the same for as long as Copyfruit is
/// installed. The silence limit is how many milliseconds either end waits to hear something before
/// it gives the connection up, and a phone asks for a long one to save its battery.
public record Hello(byte[] id, Platform platform, String name, int silence) {
    public static final int ID_BYTES = 16;

    public Hello {
        silence = Math.max(TransportConstants.SILENCE_LIMIT, Math.min(silence, TransportConstants.LONGEST_SILENCE));
    }

    public void write(DataOutputStream output) throws IOException {
        output.write(id);
        output.writeUTF(platform.label());
        output.writeUTF(name);
        output.writeInt(silence);
        output.flush();
    }

    public static Hello read(DataInputStream input) throws IOException {
        byte[] id = new byte[ID_BYTES];
        input.readFully(id);
        return new Hello(id, Platform.of(input.readUTF()), input.readUTF(), input.readInt());
    }

    public String key() {
        return HexFormat.of().formatHex(id);
    }
}
