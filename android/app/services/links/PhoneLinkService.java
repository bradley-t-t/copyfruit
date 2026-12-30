package services.links;

import constants.transport.RelayConstants;
import constants.transport.TransportConstants;
import models.pairings.Hello;
import models.pairings.Pairing;
import models.platforms.Platform;
import services.logs.LogService;
import services.network.DiscoveryService;
import services.pairings.PairingService;
import services.relays.RelayService;
import services.transport.ChannelService;
import services.transport.SessionService;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;

/// Keeps the phone connected to the computer that passes copies on. It tries only while there is a
/// network to try on and someone is using the phone or has something to send, to spare the battery.
public final class PhoneLinkService {
    /// A connection quiet for this long may have died while the phone slept.
    private static final int DOUBT = 10_000;
    private static final int SETTLE_TIME = 3_000;
    private static final int LONGEST_DELAY = 60_000;
    /// How long the phone waits at the relay for a computer that is not there.
    private static final int RELAY_WAIT = 60_000;
    private final PairingService pairings;
    private final SessionService session;
    private final LogService log;
    private final Hello hello;
    private final Runnable onChange;
    private Pairing pairing;
    private QuietSocketService socket;
    private boolean isOnNetwork;
    private boolean isAwake = true;
    private boolean isHurried;
    private boolean isStopped;
    private boolean isConnected;
    private boolean isDropping;
    /// Whether only the relay reached the computer from the network the phone is on.
    private boolean isAway;
    private volatile boolean isOutdated;
    private long searchedAt = System.nanoTime() - TransportConstants.SEARCH_INTERVAL * 1_000_000L;

    /// Calls onChange from other threads when the connection comes up or goes away.
    public PhoneLinkService(Pairing pairing, PairingService pairings, SessionService session, LogService log, Hello hello, Runnable onChange) {
        this.pairing = pairing;
        this.pairings = pairings;
        this.session = session;
        this.log = log;
        this.hello = hello;
        this.onChange = onChange;
    }

    public void start() {
        new Thread(this::run, "link").start();
    }

    public synchronized void stop() {
        isStopped = true;
        drop();
        notifyAll();
    }

    public synchronized boolean isConnected() {
        return isConnected;
    }

    /// Whether the computer runs another version of Copyfruit, which this one cannot talk to.
    public boolean isOutdated() {
        return isOutdated;
    }

    /// Android moves a phone between networks, and a connection does not move with it.
    public synchronized void setOnNetwork(boolean isOnNetwork) {
        this.isOnNetwork = isOnNetwork;
        isAway = false;
        drop();
        hurry();
    }

    public synchronized void setAwake(boolean isAwake) {
        this.isAwake = isAwake;
        if (isAwake) hurry();
    }

    /// Makes sure of the connection now, for someone who just picked up the phone or sent a copy.
    public synchronized void hurry() {
        if (socket != null && socket.quietFor() > DOUBT) drop();
        isHurried = true;
        notifyAll();
    }

    /// Gives a new connection a moment to come up, and returns whether there is one. A copy offered
    /// before a dropped connection is gone would be lost with it.
    public synchronized boolean settle() throws InterruptedException {
        while (isDropping) wait();
        long end = System.nanoTime() + SETTLE_TIME * 1_000_000L;
        for (long left = SETTLE_TIME; left > 0 && !isConnected && isOnNetwork; left = (end - System.nanoTime()) / 1_000_000) wait(left);
        return isConnected;
    }

    private void run() {
        long delay = TransportConstants.RETRY_DELAY;
        try {
            while (await(delay)) {
                delay = connect() ? TransportConstants.RETRY_DELAY : Math.min(delay * 2, LONGEST_DELAY);
            }
        } catch (InterruptedException e) {
            log.write("the connection was stopped");
        }
    }

    /// Returns false once the phone is no longer paired. The delay is skipped when there is a hurry.
    private synchronized boolean await(long delay) throws InterruptedException {
        long end = System.nanoTime() + delay * 1_000_000;
        while (!isStopped) {
            long left = (end - System.nanoTime()) / 1_000_000;
            boolean isWanted = isOnNetwork && (isAwake || isHurried);
            if (isWanted && (isHurried || left <= 0)) break;
            if (isWanted) wait(left);
            else wait();
        }
        isHurried = false;
        return !isStopped;
    }

    /// Carries copies until the connection drops. Returns whether there was one. On a network where only
    /// the relay reached the computer, it goes first, because the wait for the other way loses copies.
    private boolean connect() {
        Pairing target;
        boolean isStillAway;
        synchronized (this) {
            target = pairing;
            isStillAway = isAway;
        }
        if (!isStillAway) {
            if (connect(target, false)) return true;
            if (isOutdated || search(target)) return false;
        }
        boolean wasConnected = connect(target, true);
        synchronized (this) {
            isAway = wasConnected && isOnNetwork;
        }
        return wasConnected;
    }

    private boolean connect(Pairing target, boolean isThroughRelay) {
        QuietSocketService attempt = new QuietSocketService();
        synchronized (this) {
            if (isStopped) return false;
            socket = attempt;
        }
        boolean wasConnected = false;
        try (attempt) {
            if (isThroughRelay) {
                attempt.meet(RelayService.visit(RelayService.groupRoom(target.secret()), RelayConstants.PHONE_PING_INTERVAL), RELAY_WAIT);
            } else {
                attempt.connect(new InetSocketAddress(target.host(), target.port()), TransportConstants.CONNECT_TIMEOUT);
            }
            try (ChannelService channel = ChannelService.open(attempt, target.secret(), false)) {
                hello.write(channel.output());
                channel.input().readBoolean();
                wasConnected = true;
                isOutdated = false;
                report(true);
                log.write("connected to " + target.host() + (isThroughRelay ? " through the relay" : ""));
                session.carry(channel, new Hello(new byte[Hello.ID_BYTES], Platform.UNKNOWN, target.host(), hello.silence()));
            }
        } catch (ChannelService.VersionException e) {
            isOutdated = true;
            log.write("not connected: " + e.getMessage());
        } catch (IOException e) {
            log.write((wasConnected ? "lost the computer: " : "not connected: ") + e.getMessage());
        } finally {
            report(false);
            synchronized (this) {
                socket = null;
                isDropping = false;
                notifyAll();
            }
        }
        return wasConnected;
    }

    /// Looks for a computer that is no longer at its last address, and returns whether it found it.
    private boolean search(Pairing target) {
        long now = System.nanoTime();
        if (now - searchedAt < TransportConstants.SEARCH_INTERVAL * 1_000_000L) return false;
        searchedAt = now;
        try {
            List<DiscoveryService.Found> found = DiscoveryService.find(target.port(), target.secret(), true);
            if (found.isEmpty() || found.get(0).address().equals(target.host())) return false;
            Pairing moved = target.withHost(found.get(0).address());
            synchronized (this) {
                if (isStopped) return false;
                pairing = moved;
                pairings.save(moved);
                hurry();
            }
            log.write("found the computer at " + moved.host());
            return true;
        } catch (IOException e) {
            log.write("cannot search the network: " + e.getMessage());
            return false;
        }
    }

    /// Tells the screens after every try, because each can end for another reason.
    private void report(boolean isConnected) {
        synchronized (this) {
            this.isConnected = isConnected;
            notifyAll();
        }
        onChange.run();
    }

    private void drop() {
        if (socket == null) return;
        isDropping = isConnected;
        try {
            socket.close();
        } catch (IOException e) {
            log.write("could not close a connection: " + e.getMessage());
        }
    }
}
