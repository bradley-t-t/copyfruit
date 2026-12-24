package services.transport;

import constants.transport.TransportConstants;
import models.pairings.PairingModel;
import services.logs.LogService;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;

/// Runs on a Mac, joins the PC, and joins again whenever the connection drops.
public final class LinkService {
    private final PairingModel pairing;
    private final SessionService session;
    private final LogService log;
    private String lastProblem = "";

    public LinkService(PairingModel pairing, SessionService session, LogService log) {
        this.pairing = pairing;
        this.session = session;
        this.log = log;
    }

    public void run() throws InterruptedException {
        while (true) {
            try (Socket socket = new Socket(route())) {
                socket.connect(address(), TransportConstants.CONNECT_TIMEOUT);
                try (ChannelService channel = ChannelService.open(socket, pairing.secret(), false)) {
                    boolean isCarrier = channel.input().readBoolean();
                    lastProblem = "";
                    log.write("connected to " + pairing.host() + (isCarrier ? "" : " to send files, another Mac carries the rest"));
                    if (isCarrier) {
                        session.carry(channel);
                    } else {
                        session.sendFiles(channel);
                    }
                }
            } catch (IOException e) {
                report(e);
            }
            Thread.sleep(TransportConstants.RETRY_DELAY);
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
