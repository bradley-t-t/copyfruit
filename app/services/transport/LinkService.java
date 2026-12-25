package services.transport;

import constants.transport.TransportConstants;
import models.pairings.Pairing;
import services.logs.LogService;
import services.network.DiscoveryService;
import services.pairings.PairingService;
import services.status.StatusService;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.util.List;

/// Runs on a Mac, joins the PC, and joins again whenever the connection drops. When the PC is no
/// longer at its last address, looks for it on the network.
public final class LinkService {
    private final PairingService pairings;
    private final SessionService session;
    private final LogService log;
    private final StatusService status;
    private Pairing pairing;
    private String lastProblem = "";
    private long searchedAt = System.nanoTime() - TransportConstants.SEARCH_INTERVAL * 1_000_000L;

    public LinkService(Pairing pairing, PairingService pairings, SessionService session, LogService log, StatusService status) {
        this.pairing = pairing;
        this.session = session;
        this.log = log;
        this.pairings = pairings;
        this.status = status;
    }

    public void run() throws InterruptedException {
        status.set(StatusService.State.WAITING);
        while (true) {
            try (Socket socket = new Socket(route())) {
                socket.connect(address(), TransportConstants.CONNECT_TIMEOUT);
                try (ChannelService channel = ChannelService.open(socket, pairing.secret(), false)) {
                    boolean isCarrier = channel.input().readBoolean();
                    lastProblem = "";
                    status.set(StatusService.State.CONNECTED);
                    log.write("connected to " + pairing.host() + (isCarrier ? "" : " to send files, another Mac carries the rest"));
                    if (isCarrier) {
                        session.carry(channel);
                    } else {
                        session.sendFiles(channel);
                    }
                }
            } catch (IOException e) {
                report(e);
                search();
            }
            Thread.sleep(TransportConstants.RETRY_DELAY);
        }
    }

    /// Behind a proxy the PC is on another network, where a search cannot reach.
    private void search() {
        long now = System.nanoTime();
        if (pairing.proxy() != null || now - searchedAt < TransportConstants.SEARCH_INTERVAL * 1_000_000L) {
            // A Mac barred from its network stays barred until a search gets out.
            if (status.get() == StatusService.State.CONNECTED) status.set(StatusService.State.WAITING);
            return;
        }
        searchedAt = now;
        try {
            List<DiscoveryService.Found> found = DiscoveryService.find(pairing.port(), pairing.secret(), true);
            status.set(StatusService.State.WAITING);
            if (found.isEmpty() || found.getFirst().address().equals(pairing.host())) return;
            pairing = pairing.withHost(found.getFirst().address());
            pairings.save(pairing);
            log.write("found the PC at " + pairing.host());
        } catch (IOException e) {
            if (status.get() != StatusService.State.NO_NETWORK) log.write("cannot search the network: " + e.getMessage());
            status.set(StatusService.State.NO_NETWORK);
        }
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
