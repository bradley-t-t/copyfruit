package services.transport;

import constants.transport.TransportConstants;
import models.clips.Clip;
import services.clipboards.ClipSyncService;
import services.logs.LogService;
import services.status.StatusService;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Predicate;

/// Carries copies over one connection until it drops.
public final class SessionService {
    private static final int HEARTBEAT = 0;
    private static final int CLIP = 1;
    private final ClipSyncService sync;
    private final ClipTransferService transfer;
    private final LogService log;
    private final StatusService status;
    private final Runnable onRefused;

    /// Runs onRefused the first time macOS keeps a file from another Apple device closed.
    public SessionService(ClipSyncService sync, ClipTransferService transfer, LogService log, StatusService status, Runnable onRefused) {
        this.sync = sync;
        this.transfer = transfer;
        this.log = log;
        this.status = status;
        this.onRefused = onRefused;
    }

    /// Carries every copy both ways. Returns only by throwing, when the other computer goes away.
    public void carry(ChannelService channel) throws IOException {
        run(channel, clip -> true);
    }

    /// Sends only the files copied on this Mac, which macOS lets no other Mac open.
    public void sendFiles(ChannelService channel) throws IOException {
        run(channel, clip -> !clip.files().isEmpty() && !clip.isRelayed());
    }

    /// Takes copies and sends none back.
    public void receive(ChannelService channel) throws IOException {
        run(channel, null);
    }

    private void run(ChannelService channel, Predicate<Clip> outgoing) throws IOException {
        ReentrantLock writing = new ReentrantLock();
        Consumer<Clip> sender = clip -> {
            if (outgoing.test(clip)) send(channel, writing, clip);
        };
        Thread heartbeat = Thread.ofVirtual().name("heartbeat").start(() -> beat(channel, writing));
        try {
            if (outgoing != null) sync.connect(sender);
            while (true) {
                int kind = channel.input().readUnsignedByte();
                if (kind == HEARTBEAT) continue;
                if (kind != CLIP) throw new IOException("Unknown message");
                ClipSyncService.Arrival arrival = sync.arriving(outgoing != null);
                apply(transfer.receive(channel.input()), arrival);
            }
        } finally {
            sync.disconnect(sender);
            heartbeat.interrupt();
            channel.close();
        }
    }

    private void apply(Clip clip, ClipSyncService.Arrival arrival) {
        try {
            sync.apply(clip, arrival);
        } catch (IllegalStateException e) {
            log.write("could not place a copy: " + e.getMessage());
        }
    }

    private void send(ChannelService channel, ReentrantLock writing, Clip clip) {
        boolean[] begun = {false};
        writing.lock();
        try {
            transfer.send(clip, channel.output(), () -> {
                begun[0] = true;
                announce(channel.output());
            });
            log.write("sent " + clip.describe());
            if (clip.isRelayed() && !clip.files().isEmpty()) status.allowFiles();
        } catch (IOException | UncheckedIOException e) {
            log.write("could not send a copy: " + e.getMessage() + (isRefused(e)
                    ? " (macOS opens files from other Apple devices only to apps with Full Disk Access)" : ""));
            if (clip.isRelayed() && isRefused(e) && status.refuseFiles()) onRefused.run();
            // Half a copy is on the wire, so the only way back in step is a new connection.
            if (begun[0]) close(channel);
        } finally {
            writing.unlock();
        }
    }

    /// macOS reports a missing permission as a plain error, not as access denied.
    private static boolean isRefused(Exception e) {
        return e instanceof AccessDeniedException || e.getMessage() != null && e.getMessage().endsWith("Operation not permitted");
    }

    private static void announce(DataOutputStream output) {
        try {
            output.writeByte(CLIP);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void beat(ChannelService channel, ReentrantLock writing) {
        try {
            while (true) {
                Thread.sleep(TransportConstants.HEARTBEAT);
                writing.lock();
                try {
                    channel.output().writeByte(HEARTBEAT);
                    channel.output().flush();
                } finally {
                    writing.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            close(channel);
        }
    }

    private static void close(ChannelService channel) {
        try {
            channel.close();
        } catch (IOException e) {
            Thread.currentThread().interrupt();
        }
    }
}
