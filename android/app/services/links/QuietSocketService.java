package services.links;

import android.os.SystemClock;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

/// A connection that knows how long nothing has passed over it. A phone that slept cannot tell
/// whether the computer is still there, and making a new connection is quicker than finding out.
public final class QuietSocketService extends Socket {
    private volatile long usedAt = SystemClock.elapsedRealtime();

    /// In milliseconds.
    public long quietFor() {
        return SystemClock.elapsedRealtime() - usedAt;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return new FilterInputStream(super.getInputStream()) {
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
        return new FilterOutputStream(super.getOutputStream()) {
            @Override
            public void write(byte[] data, int offset, int length) throws IOException {
                out.write(data, offset, length);
                usedAt = SystemClock.elapsedRealtime();
            }
        };
    }
}
