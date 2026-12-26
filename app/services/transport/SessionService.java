package services.transport;

import models.clips.Clip;
import models.pairings.Hello;
import models.peers.Peer;
import services.clipboards.ClipSyncService;
import services.logs.LogService;
import services.status.StatusService;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.util.function.Predicate;

/// Carries copies over one connection until it drops.
public final class SessionService {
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

    /// Carries every copy both ways. Returns only by throwing, when the other device goes away.
    public void carry(ChannelService channel, Hello other) throws IOException {
        run(channel, other, clip -> true);
    }

    /// Sends only the files copied on this Mac, which macOS lets no other Mac open.
    public void sendFiles(ChannelService channel, Hello other) throws IOException {
        run(channel, other, clip -> !clip.files().isEmpty() && !clip.isRelayed());
    }

    /// Takes copies and sends none back.
    public void receive(ChannelService channel, Hello other) throws IOException {
        run(channel, other, null);
    }

    private void run(ChannelService channel, Hello other, Predicate<Clip> outgoing) throws IOException {
        channel.limitSilence(other.silence());
        WireService wire = new WireService(channel, other.silence());
        Peer peer = new Peer(other.key(), other.platform().isApple(),
                outgoing == null ? null : clip -> outgoing.test(clip) && send(wire, clip));
        try {
            if (outgoing != null) sync.connect(peer);
            while (true) {
                switch (wire.next()) {
                    case HEARTBEAT -> { }
                    case RECEIVED -> sync.confirm(peer);
                    case CLIP -> {
                        ClipSyncService.Arrival arrival = sync.arriving(peer);
                        Clip clip = transfer.receive(channel.input());
                        wire.confirm();
                        apply(clip, arrival);
                    }
                }
            }
        } finally {
            sync.disconnect(peer);
            wire.close();
        }
    }

    private void apply(Clip clip, ClipSyncService.Arrival arrival) {
        try {
            sync.apply(clip, arrival);
        } catch (IllegalStateException e) {
            log.write("could not place a copy: " + e.getMessage());
        }
    }

    /// Returns false when nothing of the copy left this device.
    private boolean send(WireService wire, Clip clip) {
        boolean[] begun = {false};
        try {
            wire.write(output -> transfer.send(clip, output, () -> {
                begun[0] = true;
                announce(output);
            }));
            log.write("sent " + clip.describe());
            if (clip.isRelayed() && !clip.files().isEmpty()) status.allowFiles();
        } catch (IOException | UncheckedIOException e) {
            log.write("could not send a copy: " + e.getMessage() + (isRefused(e)
                    ? " (macOS opens files from other Apple devices only to apps with Full Disk Access)" : ""));
            if (clip.isRelayed() && isRefused(e) && status.refuseFiles()) onRefused.run();
            // Half a copy is on the wire, so the only way back in step is a new connection.
            if (begun[0]) wire.close();
        }
        return begun[0];
    }

    /// macOS reports a missing permission as a plain error, not as access denied.
    private static boolean isRefused(Exception e) {
        return e instanceof AccessDeniedException || e.getMessage() != null && e.getMessage().endsWith("Operation not permitted");
    }

    private static void announce(DataOutputStream output) {
        try {
            output.writeByte(WireService.Kind.CLIP.ordinal());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
