package services.relays;

import constants.transport.RelayConstants;
import utils.encodings.HexUtility;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Optional;

/// Connects devices on different networks. Both ends connect out to a relay, which passes on what it
/// cannot read: everything is encrypted with a secret or a code it never sees.
public final class RelayService {
    private static final URI SERVER = URI.create(RelayConstants.ADDRESS);
    private static final String GUEST = "guest ";
    private static final String OPEN = "open";
    private static final int TAKEN = 409;
    private static final int NOBODY = 410;

    private RelayService() {
    }

    /// Nobody shows a code with these digits.
    public static final class NobodyException extends IOException {
        private NobodyException(IOException cause) {
            super("No device shows this code", cause);
        }
    }

    /// Where a group's devices meet. The hash tells the relay nothing about the secret.
    public static String groupRoom(byte[] secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return "group/" + HexUtility.write(mac.doFinal("Copyfruit relay room".getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /// Where a device that shows a code waits for the one where it is typed.
    public static String codeRoom(String digits) {
        return "code/" + digits;
    }

    /// Waits at a room for other devices.
    public static final class Host implements AutoCloseable {
        private final String room;
        private final MessageService messages;

        private Host(String room, MessageService messages) {
            this.room = room;
            this.messages = messages;
        }

        /// Returns the ticket of the next device that arrives, for answer.
        public String next() throws IOException {
            while (true) {
                String text = messages.receive().text();
                if (text != null && text.startsWith(GUEST)) return text.substring(GUEST.length());
            }
        }

        public Socket answer(String ticket) throws IOException {
            return new Guest(reach(room + "/answer?ticket=" + ticket, RelayConstants.PING_INTERVAL)).meet(RelayConstants.CONNECT_TIMEOUT);
        }

        @Override
        public void close() {
            messages.close();
        }
    }

    public static Host host(String room) throws IOException {
        return new Host(room, reach(room + "/host", RelayConstants.PING_INTERVAL));
    }

    /// Returns empty when another device already waits at this room.
    public static Optional<Host> hostNew(String room) throws IOException {
        try {
            return Optional.of(host(room));
        } catch (MessageService.RefusedException e) {
            if (e.status() == TAKEN) return Optional.empty();
            throw e;
        }
    }

    /// Arrives at a room, whether or not the other device is there.
    public static Guest visit(String room, int interval) throws IOException {
        try {
            return new Guest(reach(room + "/guest", interval));
        } catch (MessageService.RefusedException e) {
            throw e.status() == NOBODY ? new NobodyException(e) : e;
        }
    }

    /// Waits at a room for the other device. Closing it ends the wait.
    public static final class Guest implements AutoCloseable {
        private final MessageService messages;

        private Guest(MessageService messages) {
            this.messages = messages;
        }

        /// Returns the connection to the other device, or throws IOException when it does not come
        /// within this many milliseconds.
        public Socket meet(int patience) throws IOException {
            Thread limit = new Thread(() -> {
                try {
                    Thread.sleep(patience);
                    messages.close();
                } catch (InterruptedException e) {
                    // The other device came in time.
                }
            }, "relay patience");
            limit.setDaemon(true);
            limit.start();
            try {
                while (!OPEN.equals(messages.receive().text())) { }
                return new RelaySocketService(messages);
            } catch (IOException e) {
                messages.close();
                throw new IOException("The other device is not at the relay", e);
            } finally {
                limit.interrupt();
            }
        }

        @Override
        public void close() {
            messages.close();
        }
    }

    private static MessageService reach(String path, int interval) throws IOException {
        return new MessageService(SERVER, "/v1/" + path, RelayConstants.CONNECT_TIMEOUT, interval);
    }
}
