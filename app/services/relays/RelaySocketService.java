package services.relays;

import constants.transport.RelayConstants;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.Deque;

/// A connection to another device through the relay that is used like one straight to it. The reader
/// tells the writer how much it has taken, and the writer stops when too much is on its way, because
/// the relay would otherwise have to hold everything a slow device has not read.
public final class RelaySocketService extends Socket {
    private static final String TAKEN = "taken ";
    private static final int REPORT_BYTES = RelayConstants.WINDOW_BYTES / 4;
    private final MessageService messages;
    private final Deque<byte[]> arrived = new ArrayDeque<>();
    private final InputStream input = new Input();
    private final OutputStream output = new Output();
    private int position;
    private int unread;
    private int untold;
    private int onItsWay;
    private int timeout;
    private IOException end;

    /// Takes over a connection the relay has joined to another device.
    RelaySocketService(MessageService messages) {
        this.messages = messages;
        Thread reader = new Thread(this::read, "relay reader");
        reader.setDaemon(true);
        reader.start();
    }

    private void read() {
        try {
            while (true) {
                MessageService.Message message = messages.receive();
                synchronized (this) {
                    if (message.data() != null) {
                        unread += message.data().length;
                        if (unread > RelayConstants.WINDOW_BYTES) throw new IOException("The other device sent more than it may");
                        if (message.data().length > 0) arrived.add(message.data());
                    } else if (message.text().startsWith(TAKEN)) {
                        onItsWay -= Integer.parseInt(message.text().substring(TAKEN.length()));
                    }
                    notifyAll();
                }
            }
        } catch (IOException | NumberFormatException e) {
            finish(new IOException(e.getMessage() == null ? "The connection through the relay ended" : e.getMessage(), e));
        }
    }

    private void finish(IOException reason) {
        synchronized (this) {
            if (end == null) end = reason;
            notifyAll();
        }
        messages.close();
    }

    @Override
    public InputStream getInputStream() {
        return input;
    }

    @Override
    public OutputStream getOutputStream() {
        return output;
    }

    @Override
    public synchronized void setSoTimeout(int milliseconds) {
        timeout = milliseconds;
    }

    /// The connection to the relay already sends without delay.
    @Override
    public void setTcpNoDelay(boolean isOn) {
    }

    @Override
    public void close() {
        finish(new SocketException("Socket closed"));
    }

    private int take(byte[] target, int offset, int length) throws IOException {
        int part;
        int told = 0;
        synchronized (this) {
            long until = System.nanoTime() + timeout * 1_000_000L;
            while (arrived.isEmpty()) {
                if (end != null) throw end;
                long left = timeout == 0 ? 0 : (until - System.nanoTime()) / 1_000_000;
                if (timeout > 0 && left <= 0) throw new SocketTimeoutException("The other device fell silent");
                pause(left);
            }
            byte[] first = arrived.getFirst();
            part = Math.min(length, first.length - position);
            System.arraycopy(first, position, target, offset, part);
            position += part;
            unread -= part;
            if (position == first.length) {
                arrived.removeFirst();
                position = 0;
            }
            untold += part;
            if (untold >= REPORT_BYTES) {
                told = untold;
                untold = 0;
            }
        }
        if (told > 0) messages.send(TAKEN + told);
        return part;
    }

    private void give(byte[] data, int offset, int length) throws IOException {
        for (int sent = 0; sent < length; ) {
            int part = Math.min(RelayConstants.MESSAGE_BYTES, length - sent);
            synchronized (this) {
                while (end == null && onItsWay + part > RelayConstants.WINDOW_BYTES) pause(0);
                if (end != null) throw end;
                onItsWay += part;
            }
            messages.send(data, offset + sent, part);
            sent += part;
        }
    }

    /// Zero waits for as long as it takes.
    private void pause(long milliseconds) throws IOException {
        try {
            wait(milliseconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }

    private final class Input extends InputStream {
        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return take(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            return length == 0 ? 0 : take(target, offset, length);
        }
    }

    private final class Output extends OutputStream {
        @Override
        public void write(int value) throws IOException {
            give(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            give(data, offset, length);
        }
    }
}
