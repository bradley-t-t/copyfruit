package services.clipboards;

import constants.transport.TransportConstants;
import models.clips.ClipModel;
import services.logs.LogService;

import java.util.Optional;
import java.util.function.Consumer;

/// Watches this computer's clipboard and applies copies from the other one. A copy that came from
/// the other computer is never reported back, and the newest copy wins.
public final class ClipSyncService {
    private static final int READ_ATTEMPTS = 10;
    private final ClipboardService clipboard;
    private final LogService log;
    private final Object lock = new Object();
    private Consumer<ClipModel> listener;
    private long seen;
    private String last = "";
    private ClipModel recent;
    private long recentAt;

    public ClipSyncService(ClipboardService clipboard, LogService log) {
        this.clipboard = clipboard;
        this.log = log;
        this.seen = clipboard.revision();
    }

    public void start() {
        Thread.ofPlatform().name("watch").start(this::watch);
    }

    /// Starts reporting copies, beginning with one made moments ago while nothing was connected.
    public void connect(Consumer<ClipModel> listener) {
        ClipModel waiting;
        synchronized (lock) {
            this.listener = listener;
            waiting = System.currentTimeMillis() - recentAt < TransportConstants.CLIP_LIFETIME ? recent : null;
            recent = null;
        }
        if (waiting != null) listener.accept(waiting);
    }

    public void disconnect(Consumer<ClipModel> listener) {
        synchronized (lock) {
            if (this.listener == listener) this.listener = null;
        }
    }

    public void apply(ClipModel clip) {
        String fingerprint = clip.fingerprint();
        synchronized (lock) {
            clipboard.write(clip);
            seen = clipboard.revision();
            last = fingerprint;
            recent = null;
        }
        log.write("received " + clip.describe());
    }

    private void watch() {
        while (true) {
            try {
                Thread.sleep(TransportConstants.WATCH_INTERVAL);
                check();
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                log.write("could not read the clipboard: " + e.getMessage());
            }
        }
    }

    private void check() throws InterruptedException {
        long revision = clipboard.revision();
        synchronized (lock) {
            if (revision == seen) return;
        }
        Optional<ClipModel> found = settle(revision);
        String fingerprint = found.map(ClipModel::fingerprint).orElse("");
        Consumer<ClipModel> target;
        synchronized (lock) {
            // Something newer arrived during the read, so this copy has already lost.
            if (clipboard.revision() != revision) return;
            seen = revision;
            if (found.isEmpty() || fingerprint.equals(last)) return;
            last = fingerprint;
            target = listener;
            if (target == null) {
                recent = found.get();
                recentAt = System.currentTimeMillis();
            }
        }
        log.write("copied " + found.get().describe());
        if (target != null) target.accept(found.get());
    }

    /// A program can announce a copy a moment before filling it in, so an empty one is read again.
    private Optional<ClipModel> settle(long revision) throws InterruptedException {
        Optional<ClipModel> found = Optional.empty();
        for (int attempt = 0; attempt < READ_ATTEMPTS && clipboard.revision() == revision; attempt++) {
            found = clipboard.read();
            if (found.isPresent()) break;
            Thread.sleep(TransportConstants.WATCH_INTERVAL / 2);
        }
        return found;
    }
}
