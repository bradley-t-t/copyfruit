package services.transport;

import constants.transport.TransportConstants;
import models.pairings.Hello;
import models.pairings.Pairing;
import models.platforms.Platform;
import services.logs.LogService;
import services.network.DiscoveryService;
import services.status.StatusService;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;

/// Runs on the hub and waits for paired devices. Every device carries every copy, except that the
/// Macs share a clipboard already: one Mac carries every copy for all of them, and any other sends
/// only its own files. One of those takes over when the first stays away. A hub that is a Mac does
/// the carrying itself.
public final class HubService {
    private final Pairing pairing;
    private final SessionService session;
    private final LogService log;
    private final StatusService status;
    private final Semaphore seat;
    private final Map<String, Member> members = new ConcurrentHashMap<>();

    private record Member(Hello hello, ChannelService channel, boolean isHelper, CountDownLatch gone) {
    }

    public HubService(Pairing pairing, SessionService session, LogService log, StatusService status, Platform platform) {
        this.pairing = pairing;
        this.session = session;
        this.log = log;
        this.status = status;
        this.seat = new Semaphore(platform.isApple() ? 0 : 1);
    }

    public void run() throws IOException {
        try (ServerSocket server = new ServerSocket(pairing.port())) {
            log.write("waiting for devices on port " + pairing.port());
            status.set(StatusService.State.WAITING);
            start("answers", this::answer);
            while (true) {
                Socket socket = server.accept();
                start("device", () -> serve(socket));
            }
        }
    }

    private static void start(String name, Runnable work) {
        Thread thread = new Thread(work, name);
        thread.setDaemon(true);
        thread.start();
    }

    /// Lets a paired device find this computer again after its address changes.
    private void answer() {
        try (DatagramSocket finder = new DatagramSocket(pairing.port())) {
            DiscoveryService.answer(finder, pairing.secret(), "");
        } catch (IOException e) {
            log.write("devices cannot find this computer by themselves: " + e.getMessage());
        }
    }

    private void serve(Socket socket) {
        String name = socket.getInetAddress().getHostAddress();
        try (socket; ChannelService channel = ChannelService.open(socket, pairing.secret(), true)) {
            Hello hello = Hello.read(channel.input());
            name = hello.name();
            join(channel, hello);
        } catch (IOException e) {
            log.write("lost " + name + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /// A device that changes network comes back before its old connection is known to be dead, so
    /// the new one closes the old one and takes its place.
    private void join(ChannelService channel, Hello hello) throws IOException, InterruptedException {
        Member older = members.get(hello.key());
        while (older != null) {
            older.channel().close();
            older.gone().await();
            older = members.get(hello.key());
        }
        boolean isSeated = hello.platform().isApple() && seat.tryAcquire();
        boolean isHelper = hello.platform().isApple() && !isSeated;
        Member member = new Member(hello, channel, isHelper, new CountDownLatch(1));
        try {
            if (members.putIfAbsent(hello.key(), member) != null) throw new IOException("It joined twice at once");
            showStatus();
            channel.output().writeBoolean(!isHelper);
            channel.output().flush();
            log.write("connected to " + hello.name() + (isHelper ? " for its files" : ""));
            if (isHelper) session.receive(channel, hello);
            else session.carry(channel, hello);
        } finally {
            members.remove(hello.key(), member);
            showStatus();
            if (isSeated) {
                seat.release();
                start("seat", this::offerSeat);
            }
            member.gone().countDown();
        }
    }

    private synchronized void showStatus() {
        status.set(members.isEmpty() ? StatusService.State.WAITING : StatusService.State.CONNECTED);
    }

    /// Gives the first Mac time to return, then drops the others so that they join again and one
    /// of them takes the seat.
    private void offerSeat() {
        try {
            Thread.sleep(TransportConstants.SILENCE_LIMIT);
        } catch (InterruptedException e) {
            return;
        }
        if (seat.availablePermits() == 0) return;
        for (Member member : members.values()) {
            if (!member.isHelper()) continue;
            try {
                member.channel().close();
            } catch (IOException e) {
                log.write("could not drop a Mac: " + e.getMessage());
            }
        }
    }
}
