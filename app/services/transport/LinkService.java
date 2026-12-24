package services.transport;

import constants.transport.TransportConstants;
import models.pairings.PairingModel;
import services.logs.LogService;

import java.io.IOException;
import java.net.InetSocketAddress;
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
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(pairing.host(), pairing.port()), TransportConstants.CONNECT_TIMEOUT);
                try (ChannelService channel = ChannelService.open(socket, pairing.secret(), false)) {
                    if (!channel.input().readBoolean()) throw new IOException("another Mac is already carrying copies");
                    lastProblem = "";
                    log.write("connected to " + pairing.host());
                    session.run(channel);
                }
            } catch (IOException e) {
                report(e);
            }
            Thread.sleep(TransportConstants.RETRY_DELAY);
        }
    }

    /// Says a problem once, not on every retry.
    private void report(IOException e) {
        String problem = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (!problem.equals(lastProblem)) log.write("not connected: " + problem);
        lastProblem = problem;
    }
}
