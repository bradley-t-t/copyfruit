package models.peers;

import constants.transport.TransportConstants;
import models.clips.Clip;
import models.clips.Copy;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Predicate;

/// One connected device, and the newest copy it still has to get. `ClipSyncService` guards every
/// field with its own lock.
public final class Peer {
    private static final long CROSSING_NANOS = TransportConstants.CROSSING_LIMIT * 1_000_000L;
    /// The Macs share one clipboard, so what one of them has had, all have.
    private static final String APPLE = "apple";
    private final String key;
    private final boolean isApple;
    private final Predicate<Clip> sender;
    /// Numbers of the copies sent that the device has not confirmed, oldest first.
    private final Deque<Long> unconfirmed = new ArrayDeque<>();
    private Copy next;
    private boolean isSending;
    private boolean isClosed;
    private long sentAt = System.nanoTime() - CROSSING_NANOS;

    /// The sender returns false when a copy cannot be sent at all. It is null for a device that only
    /// sends.
    public Peer(String id, boolean isApple, Predicate<Clip> sender) {
        this.key = isApple ? APPLE : id;
        this.isApple = isApple;
        this.sender = sender;
    }

    public String key() {
        return key;
    }

    public boolean isApple() {
        return isApple;
    }

    public boolean isListening() {
        return sender != null;
    }

    public boolean isClosed() {
        return isClosed;
    }

    public void close() {
        isClosed = true;
    }

    public void offer(Copy copy) {
        next = copy;
    }

    public Copy next() {
        return next;
    }

    /// Takes the next copy to send. The number is noted first, because the device can confirm a
    /// copy before the send returns.
    public Copy begin() {
        Copy copy = next;
        next = null;
        isSending = true;
        unconfirmed.addLast(copy.number());
        return copy;
    }

    public boolean send(Copy copy) {
        return sender.test(copy.clip());
    }

    public void finish() {
        isSending = false;
        sentAt = System.nanoTime();
    }

    /// Forgets a copy that never left.
    public void withdraw(long number) {
        unconfirmed.removeLastOccurrence(number);
    }

    /// Returns the number of the copy the device now has, or 0 when it confirmed one too many.
    public long confirm() {
        Long number = unconfirmed.pollFirst();
        return number == null ? 0 : number;
    }

    /// Whether a copy sent from here may have reached the device after it made one of its own, which
    /// started to arrive at this moment.
    public boolean isCrossing(long arrivedAt) {
        return sender != null && (next != null || isSending || sentAt - arrivedAt > -CROSSING_NANOS);
    }
}
