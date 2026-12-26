package services.clipboards;

import constants.transport.TransportConstants;
import models.clips.Clip;
import models.clips.Copy;
import models.peers.Peer;
import models.platforms.Platform;
import services.logs.LogService;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/// Watches this device's clipboard, applies copies from the others, and on the hub passes each copy
/// on to every other device. A copy is never reported back to the device it came from, and the
/// newest copy wins. The one exception settles two copies that cross on the way: the hub returns
/// the one it chose to the device that made it, so all hold the same. Only the hub returns
/// anything, so it ends there.
public final class ClipSyncService {
    private static final int READ_ATTEMPTS = 10;
    private final ClipboardService clipboard;
    private final LogService log;
    private final boolean isHub;
    private final boolean isApple;
    private final Object lock = new Object();
    private final Set<Peer> peers = new LinkedHashSet<>();
    /// The number of the newest copy each device is known to have.
    private final Map<String, Long> delivered = new HashMap<>();
    private Copy recent;
    private long seen;
    /// The content last carried or reported, and the revision at which the clipboard held it.
    private String last = "";
    private long held = -1;
    /// The content last copied here.
    private String made = "";
    /// Copies are numbered as they are made here or start to arrive, so the newest can be told
    /// from one that only finished later.
    private long numbered;
    private long placed;
    /// The number of a private copy while the clipboard holds one, otherwise 0.
    private long hidden;

    /// A copy that has started to arrive, and when. It crossed when one from here could have reached
    /// the device after it was made there.
    public record Arrival(Peer from, long number, long at, boolean isCrossed) {
    }

    public ClipSyncService(ClipboardService clipboard, LogService log, boolean isHub, Platform platform) {
        this.clipboard = clipboard;
        this.log = log;
        this.isHub = isHub;
        this.isApple = platform.isApple();
        this.seen = clipboard.revision();
    }

    public void start() {
        new Thread(this::watch, "watch").start();
    }

    /// Starts reporting copies to a device, beginning with one made moments ago that it has not had.
    /// Each device is sent to on a thread of its own, so a slow one holds up nobody else.
    public void connect(Peer peer) {
        synchronized (lock) {
            peers.add(peer);
            if (recent != null && delivered.getOrDefault(peer.key(), 0L) < recent.number()) peer.offer(recent);
        }
        Thread sender = new Thread(() -> deliver(peer), "send");
        sender.setDaemon(true);
        sender.start();
    }

    public void disconnect(Peer peer) {
        synchronized (lock) {
            peers.remove(peer);
            peer.close();
            lock.notifyAll();
        }
    }

    /// Records that the device has all of the oldest copy it had not confirmed.
    public void confirm(Peer peer) {
        synchronized (lock) {
            markDelivered(peer, peer.confirm());
        }
    }

    /// Numbers a copy that is starting to arrive. Pass the result to apply once all of it is here.
    public Arrival arriving(Peer from) {
        synchronized (lock) {
            long now = System.nanoTime();
            return new Arrival(from, ++numbered, now, isHub && from.isCrossing(now));
        }
    }

    /// Places a copy from another device, unless a newer one came while it was arriving. Throws
    /// IllegalStateException when the system refuses it, after passing it on.
    public void apply(Clip clip, Arrival arrival) {
        String fingerprint = clip.fingerprint();
        boolean isNewest;
        synchronized (lock) {
            awaitWatcher();
            isNewest = arrival.number() > Math.max(placed, hidden) && !isOlderThanPrivate(arrival, fingerprint);
            if (isNewest) {
                try {
                    // Apple brings this Mac what the user's other Macs copy, and would take a second
                    // copy of it for a new one.
                    if (!isApple || !arrival.from().isApple()) place(clip, fingerprint);
                } finally {
                    placed = arrival.number();
                    boolean isReturned = arrival.isCrossed() || isHub && arrival.from().isCrossing(arrival.at());
                    pass(new Copy(clip, arrival.number(), System.currentTimeMillis()), arrival.from(), isReturned);
                }
            }
        }
        log.write((isNewest ? "received " : "skipped for a newer copy ") + clip.describe());
    }

    private void place(Clip clip, String fingerprint) {
        // Writing what is already there would drop the forms only its own program offers.
        if (!fingerprint.equals(last) || clipboard.revision() != held) {
            clipboard.write(clip);
            seen = clipboard.revision();
            held = seen;
            hidden = 0;
        }
        last = fingerprint;
    }

    /// Queues a copy for every device that does not have it. A copy made here comes from null.
    private void pass(Copy copy, Peer from, boolean isReturned) {
        recent = copy;
        if (from != null && !isReturned) markDelivered(from, copy.number());
        for (Peer peer : peers) {
            boolean isHeld = delivered.getOrDefault(peer.key(), 0L) >= copy.number();
            peer.offer(isHeld ? null : copy);
        }
        lock.notifyAll();
    }

    private void markDelivered(Peer peer, long number) {
        delivered.merge(peer.key(), number, Math::max);
    }

    /// True for a copy made here that the hub returned after a private one was copied here. The hub
    /// sends anything else first when its clipboard has changed since.
    private boolean isOlderThanPrivate(Arrival arrival, String fingerprint) {
        return !isHub && hidden > 0 && arrival.number() == hidden + 1 && fingerprint.equals(made);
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
                try {
                    long known;
                    synchronized (lock) {
                        known = seen;
                    }
                    clipboard.awaitChange(known);
                    check();
                } catch (RuntimeException e) {
                    log.write("could not read the clipboard: " + e.getMessage());
                    Thread.sleep(TransportConstants.WATCH_INTERVAL);
                }
            } catch (InterruptedException e) {
                return;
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
            pass(new Copy(found.get(), placed, System.currentTimeMillis()), null, false);
        }
        log.write("copied " + found.get().describe());
    }

    private void deliver(Peer peer) {
        while (true) {
            Copy copy;
            try {
                synchronized (lock) {
                    while (peer.next() == null && !peer.isClosed()) lock.wait();
                    if (peer.isClosed()) return;
                    if (System.currentTimeMillis() - peer.next().at() >= TransportConstants.CLIP_LIFETIME) {
                        peer.offer(null);
                        continue;
                    }
                    copy = peer.begin();
                }
            } catch (InterruptedException e) {
                return;
            }
            boolean isSent = false;
            try {
                isSent = peer.send(copy);
            } catch (RuntimeException e) {
                log.write("could not send a copy: " + e.getMessage());
            } finally {
                synchronized (lock) {
                    peer.finish();
                    if (!isSent) {
                        peer.withdraw(copy.number());
                        markDelivered(peer, copy.number());
                    }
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
