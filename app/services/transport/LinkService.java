package services.transport;

import constants.transport.RelayConstants;
import constants.transport.TransportConstants;
import models.pairings.Hello;
import models.pairings.Pairing;
import models.platforms.Platform;
import services.logs.LogService;
import services.network.DiscoveryService;
import services.pairings.PairingService;
import services.relays.RelayService;
import services.status.StatusService;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.util.List;

/// Runs on every device but the hub, joins the hub, and joins again whenever the connection drops.
/// When the hub is no longer at its last address, looks for it on the network, then at the relay.
public final class LinkService {
    private final PairingService pairings;
    private final SessionService session;
    private final LogService log;
    private final StatusService status;
    private final Hello hello;
    private volatile Pairing pairing;
    private String lastProblem = "";
    private long searchedAt = System.nanoTime() - TransportConstants.SEARCH_INTERVAL * 1_000_000L;

    public LinkService(Pairing pairing, PairingService pairings, SessionService session, LogService log, StatusService status, Hello hello) {
        this.pairing = pairing;
        this.session = session;
        this.log = log;
        this.pairings = pairings;
        this.status = status;
        this.hello = hello;
    }

    public void run() throws InterruptedException {
        status.set(StatusService.State.WAITING);
        while (true) {
            // The hub found on this network at a new address is tried there before the relay.
            if (!joinHere() && !search()) joinAway();
            Thread.sleep(TransportConstants.RETRY_DELAY);
        }
    }

    /// Returns false when the hub was not at its last address.
    private boolean joinHere() {
        try (Socket socket = new Socket(route())) {
            socket.connect(address(), TransportConstants.CONNECT_TIMEOUT);
            return carry(socket, hello, "connected to " + pairing.host());
        } catch (IOException e) {
            report(e);
            return false;
        }
    }

    private void joinAway() {
        try (Socket socket = RelayService.visit(RelayService.groupRoom(pairing.secret()), RelayConstants.PING_INTERVAL).meet(RelayConstants.HUB_WAIT)) {
            Thread watch = new Thread(() -> watchReturn(socket), "return");
            watch.setDaemon(true);
            watch.start();
            try {
                carry(socket, new Hello(hello.id(), hello.platform(), hello.name(), RelayConstants.SILENCE_LIMIT), "connected through the relay");
            } finally {
                watch.interrupt();
            }
        } catch (IOException e) {
            report(e);
        }
    }

    /// Carries copies until the connection drops. Returns whether there was one, or throws
    /// IOException when the other end is not the hub.
    private boolean carry(Socket socket, Hello own, String success) throws IOException {
        boolean wasConnected = false;
        try (ChannelService channel = ChannelService.open(socket, pairing.secret(), false)) {
            own.write(channel.output());
            boolean isCarrier = channel.input().readBoolean();
            wasConnected = true;
            lastProblem = "";
            status.set(StatusService.State.CONNECTED);
            log.write(success + (isCarrier ? "" : " to send files, another Mac carries the rest"));
            if (isCarrier) {
                session.carry(channel, hub(own.silence()));
            } else {
                session.sendFiles(channel, hub(own.silence()));
            }
        } catch (ChannelService.VersionException e) {
            report(e);
            status.set(StatusService.State.OUTDATED);
            return true;
        } catch (IOException e) {
            if (!wasConnected) throw e;
            report(e);
            status.set(StatusService.State.WAITING);
        }
        return true;
    }

    /// Drops the connection through the relay once the hub answers on this network, so that copies
    /// between devices at home stay there.
    private void watchReturn(Socket away) {
        try {
            while (true) {
                Thread.sleep(RelayConstants.RETURN_INTERVAL);
                if (!isHere()) continue;
                log.write("the hub is on this network again");
                away.close();
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            log.write("could not leave the relay: " + e.getMessage());
        }
    }

    private boolean isHere() {
        try (Socket socket = new Socket(route())) {
            socket.connect(address(), TransportConstants.CONNECT_TIMEOUT);
            try (ChannelService channel = ChannelService.open(socket, pairing.secret(), false)) {
                return true;
            }
        } catch (IOException e) {
            return false;
        }
    }

    /// The hub as this device sees it. Only the hub cares who is an Apple device, so its own system is
    /// left out, and both ends keep to the silence this device asked for.
    private Hello hub(int silence) {
        return new Hello(new byte[Hello.ID_BYTES], Platform.UNKNOWN, pairing.host(), silence);
    }

    /// Returns whether the hub answered at a new address. Behind a proxy it is on another network, where
    /// a search cannot reach.
    private boolean search() {
        long now = System.nanoTime();
        if (pairing.proxy() != null || now - searchedAt < TransportConstants.SEARCH_INTERVAL * 1_000_000L) {
            // A Mac barred from its network stays barred until a search gets out.
            if (status.get() != StatusService.State.NO_NETWORK) status.set(StatusService.State.WAITING);
            return false;
        }
        searchedAt = now;
        try {
            List<DiscoveryService.Found> found = DiscoveryService.find(pairing.port(), pairing.secret(), true);
            status.set(StatusService.State.WAITING);
            if (found.isEmpty() || found.getFirst().address().equals(pairing.host())) return false;
            pairing = pairing.withHost(found.getFirst().address());
            pairings.save(pairing);
            log.write("found the hub at " + pairing.host());
            return true;
        } catch (IOException e) {
            if (status.get() != StatusService.State.NO_NETWORK) log.write("cannot search the network: " + e.getMessage());
            status.set(StatusService.State.NO_NETWORK);
        }
        return false;
    }

    private Proxy route() {
        return pairing.proxy() == null ? Proxy.NO_PROXY : new Proxy(Proxy.Type.SOCKS, pairing.proxy());
    }

    /// Behind a proxy the name is left for the proxy to look up.
    private InetSocketAddress address() {
        return pairing.proxy() == null
                ? new InetSocketAddress(pairing.host(), pairing.port())
                : InetSocketAddress.createUnresolved(pairing.host(), pairing.port());
    }

    /// Says a problem once, not on every retry.
    private void report(IOException e) {
        String problem = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (!problem.equals(lastProblem)) log.write("not connected: " + problem);
        lastProblem = problem;
    }
}
