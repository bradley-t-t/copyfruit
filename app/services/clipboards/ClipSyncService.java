package services.clipboards;

import constants.transport.TransportConstants;
import models.clips.Clip;
import services.logs.LogService;

import java.util.Optional;
import java.util.function.Consumer;

/// Watches this computer's clipboard and applies copies from the other one. A copy that came from
/// the other computer is never reported back, and the newest copy wins. The one exception settles
/// two copies that cross on the way: the hub places the one the other computer made and returns it
/// once, so both hold the same. The computer that joined never returns anything, so it ends there.
public final class ClipSyncService {
    private static final int READ_ATTEMPTS = 10;
    private static final long CROSSING_NANOS = TransportConstants.CROSSING_LIMIT * 1_000_000L;
    private final ClipboardService clipboard;
    private final LogService log;
    private final boolean isHub;
    private final Object lock = new Object();
    private Consumer<Clip> listener;
    private long seen;
    /// The content last carried or reported, and the revision at which the clipboard held it.
    private String last = "";
    private long held = -1;
    /// The content last copied here.
    private String made = "";
    /// The newest copy not sent yet, and whether it only goes back to the computer it came from.
    private Clip recent;
    private long recentAt;
    private boolean isReturning;
    /// Copies are numbered as they are made here or start to arrive, so the newest can be told
    /// from one that only finished later.
    private long numbered;
    private long placed;
    /// The number of a private copy while the clipboard holds one, otherwise 0.
    private long hidden;
    private boolean isSending;
    private long sentAt = System.nanoTime() - CROSSING_NANOS;

    /// A copy that has started to arrive. It crossed when one from here could have reached the other
    /// computer after it was made there.
    public record Arrival(long number, boolean isCrossed) {
    }

    public ClipSyncService(ClipboardService clipboard, LogService log, boolean isHub) {
        this.clipboard = clipboard;
        this.log = log;
        this.isHub = isHub;
        this.seen = clipboard.revision();
    }

    public void start() {
        Thread.ofPlatform().name("watch").start(this::watch);
        Thread.ofPlatform().daemon().name("send").start(this::deliver);
    }

    /// Starts reporting copies, beginning with one made moments ago while nothing was connected.
    public void connect(Consumer<Clip> listener) {
        synchronized (lock) {
            this.listener = listener;
            lock.notifyAll();
        }
    }

    public void disconnect(Consumer<Clip> listener) {
        synchronized (lock) {
            if (this.listener != listener) return;
            this.listener = null;
            // The next computer to connect may not be the one this copy came from.
            if (isReturning) recent = null;
        }
    }

    /// Numbers a copy that is starting to arrive. Pass the result to apply once all of it is here.
    public Arrival arriving(boolean isFromCarrier) {
        synchronized (lock) {
            boolean isCrossed = isHub && isFromCarrier
                    && (recent != null || isSending || System.nanoTime() - sentAt < CROSSING_NANOS);
            return new Arrival(++numbered, isCrossed);
        }
    }

    /// Places a copy from the other computer, unless a newer one came while it was arriving.
    public void apply(Clip clip, Arrival arrival) {
        String fingerprint = clip.fingerprint();
        boolean isNewest;
        synchronized (lock) {
            awaitWatcher();
            isNewest = arrival.number() > Math.max(placed, hidden) && !isOlderThanPrivate(arrival, fingerprint);
            if (isNewest) {
                // Writing what is already there would drop the forms only its own program offers.
                if (!fingerprint.equals(last) || clipboard.revision() != held) {
                    clipboard.write(clip);
                    seen = clipboard.revision();
                    held = seen;
                    hidden = 0;
                }
                last = fingerprint;
                placed = arrival.number();
                keep(arrival.isCrossed() ? clip : null, true);
            }
        }
        log.write((isNewest ? "received " : "skipped for a newer copy ") + clip.describe());
    }

    /// True for a copy made here that the hub returned after a private one was copied here. The hub
    /// sends anything else first when its clipboard has changed since.
    private boolean isOlderThanPrivate(Arrival arrival, String fingerprint) {
        return !isHub && hidden > 0 && arrival.number() == hidden + 1 && fingerprint.equals(made);
    }

    private void keep(Clip clip, boolean isReturn) {
        recent = clip;
        recentAt = System.currentTimeMillis();
        isReturning = isReturn;
        lock.notifyAll();
    }

    /// Lets the watch thread number a copy made here moments ago. The wait frees the lock, and it is
    /// short because a clipboard that cannot be read must not hold up the connection.
    private void awaitWatcher() {
        try {
            for (int attempt = 0; attempt < READ_ATTEMPTS && clipboard.revision() != seen; attempt++) {
                lock.wait(TransportConstants.WATCH_INTERVAL);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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
        Optional<Clip> found = settle(revision);
        String fingerprint = found.map(Clip::fingerprint).orElse("");
        boolean isPrivate = found.isEmpty() && clipboard.isPrivate();
        synchronized (lock) {
            // Something newer arrived during the read, so this copy has already lost.
            if (clipboard.revision() != revision) return;
            seen = revision;
            lock.notifyAll();
            hidden = isPrivate ? ++numbered : 0;
            if (found.isEmpty()) return;
            held = revision;
            if (fingerprint.equals(last)) return;
            last = fingerprint;
            made = fingerprint;
            placed = ++numbered;
            keep(found.get(), false);
        }
        log.write("copied " + found.get().describe());
    }

    /// Sends on a thread of its own, so a slow connection never stops new copies being noticed.
    private void deliver() {
        while (true) {
            Consumer<Clip> target;
            Clip clip;
            try {
                synchronized (lock) {
                    while (listener == null || recent == null) lock.wait();
                    target = listener;
                    clip = recent;
                    recent = null;
                    if (System.currentTimeMillis() - recentAt >= TransportConstants.CLIP_LIFETIME) continue;
                    isSending = true;
                }
            } catch (InterruptedException e) {
                return;
            }
            try {
                target.accept(clip);
            } catch (RuntimeException e) {
                log.write("could not send a copy: " + e.getMessage());
            } finally {
                synchronized (lock) {
                    isSending = false;
                    sentAt = System.nanoTime();
                }
            }
        }
    }

    /// A program can announce a copy a moment before filling it in, so an empty one is read again.
    private Optional<Clip> settle(long revision) throws InterruptedException {
        Optional<Clip> found = Optional.empty();
        for (int attempt = 0; attempt < READ_ATTEMPTS && clipboard.revision() == revision; attempt++) {
            found = clipboard.read();
            if (found.isPresent() || clipboard.isPrivate()) break;
            Thread.sleep(TransportConstants.WATCH_INTERVAL / 2);
        }
        return found;
    }
}
