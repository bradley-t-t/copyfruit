package services.links;

import android.os.SystemClock;
import services.relays.RelayService;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;

/// A connection that knows how long nothing has passed over it. A phone that slept cannot tell
/// whether the computer is still there, and making a new connection is quicker than finding out.
public final class QuietSocketService extends Socket {
    private volatile long usedAt = SystemClock.elapsedRealtime();
    /// The connection through the relay that carries this one, or null for one straight to the computer.
    private volatile Socket carrier;
    private RelayService.Guest visit;
    private boolean isDone;

    /// Waits at the relay for the computer, up to this many milliseconds, and goes through there.
    public void meet(RelayService.Guest guest, int patience) throws IOException {
        synchronized (this) {
            visit = guest;
            if (isDone) guest.close();
        }
        carrier = guest.meet(patience);
        usedAt = SystemClock.elapsedRealtime();
    }

    @Override
    public void setSoTimeout(int milliseconds) throws SocketException {
        if (carrier == null) super.setSoTimeout(milliseconds);
        else carrier.setSoTimeout(milliseconds);
    }

    @Override
    public void setTcpNoDelay(boolean isOn) throws SocketException {
        if (carrier == null) super.setTcpNoDelay(isOn);
    }

    @Override
    public synchronized void close() throws IOException {
        isDone = true;
        // The connection to the computer ends with the one to the relay.
        if (visit != null) visit.close();
        super.close();
    }

    /// In milliseconds.
    public long quietFor() {
        return SystemClock.elapsedRealtime() - usedAt;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return new FilterInputStream(carrier == null ? super.getInputStream() : carrier.getInputStream()) {
            @Override
            public int read() throws IOException {
                int value = in.read();
                usedAt = SystemClock.elapsedRealtime();
                return value;
            }

            @Override
            public int read(byte[] target, int offset, int length) throws IOException {
                int count = in.read(target, offset, length);
                usedAt = SystemClock.elapsedRealtime();
                return count;
            }
        };
    }

    @Override
    public OutputStream getOutputStream() throws IOException {
        return new FilterOutputStream(carrier == null ? super.getOutputStream() : carrier.getOutputStream()) {
            @Override
            public void write(byte[] data, int offset, int length) throws IOException {
                out.write(data, offset, length);
                usedAt = SystemClock.elapsedRealtime();
            }
        };
    }
}
