package services.pairings;

import constants.transport.RelayConstants;
import constants.transport.TransportConstants;
import models.pairings.Pairing;
import services.network.DiscoveryService;
import services.relays.RelayService;
import services.transport.ChannelService;
import utils.pairings.PasscodeUtility;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/// Runs during setup on the device where the code is typed, and gets the pairing from the one that
/// shows it.
public final class PairingGuestService {
    private PairingGuestService() {
    }

    /// Why setup could not finish, in the terms the window explains.
    public enum Problem { NO_NETWORK, NO_DEVICE, UNREACHABLE, WRONG_CODE, OUTDATED }

    public static final class PairingException extends Exception {
        private final Problem problem;

        public PairingException(Problem problem, Throwable cause) {
            super(problem.name(), cause);
            this.problem = problem;
        }

        public Problem problem() {
            return problem;
        }
    }

    /// Looks for the other device when no address is given, first on this network and then through the
    /// relay. When several show a code at once, the code tells which one is meant.
    public static Pairing pair(String code, String address, String name) throws PairingException {
        PairingException problem = new PairingException(Problem.NO_DEVICE, null);
        try {
            for (String candidate : address.isBlank() ? search() : List.of(address.strip())) {
                try {
                    return join(candidate, PasscodeUtility.secret(code), name);
                } catch (PairingException e) {
                    problem = e;
                }
            }
        } catch (PairingException e) {
            problem = e;
        }
        if (PasscodeUtility.room(code).isEmpty() || !address.isBlank()) throw problem;
        return joinAway(code, name, problem);
    }

    /// Keeps the problem met on this network when the relay cannot be reached to do better.
    private static Pairing joinAway(String code, String name, PairingException problem) throws PairingException {
        try (Socket socket = RelayService.visit(RelayService.codeRoom(PasscodeUtility.room(code)), RelayConstants.PING_INTERVAL).meet(RelayConstants.CONNECT_TIMEOUT)) {
            socket.setSoTimeout(RelayConstants.CONNECT_TIMEOUT);
            return receive(socket, PasscodeUtility.agree(socket, PasscodeUtility.secret(code), false), "", name);
        } catch (RelayService.NobodyException e) {
            throw new PairingException(Problem.WRONG_CODE, e);
        } catch (IOException e) {
            throw problem;
        }
    }

    private static List<String> search() throws PairingException {
        List<String> addresses = new ArrayList<>();
        try {
            DiscoveryService.find(TransportConstants.PAIRING_PORT, DiscoveryService.SETUP_KEY, false)
                    .forEach(found -> addresses.add(found.address()));
        } catch (IOException e) {
            throw new PairingException(Problem.NO_NETWORK, e);
        }
        return addresses;
    }

    private static Pairing join(String address, String code, String name) throws PairingException {
        try (Socket socket = new Socket(Proxy.NO_PROXY)) {
            socket.connect(new InetSocketAddress(address, TransportConstants.PAIRING_PORT), TransportConstants.CONNECT_TIMEOUT);
            socket.setSoTimeout(TransportConstants.CONNECT_TIMEOUT);
            byte[] key = PasscodeUtility.agree(socket, code, false);
            return receive(socket, key, address, name);
        } catch (IOException e) {
            throw new PairingException(Problem.UNREACHABLE, e);
        }
    }

    private static Pairing receive(Socket socket, byte[] key, String address, String name) throws PairingException {
        try (ChannelService channel = ChannelService.open(socket, key, false)) {
            channel.output().writeUTF(name);
            channel.output().flush();
            String hub = channel.input().readUTF();
            int port = channel.input().readInt();
            byte[] secret = new byte[Pairing.SECRET_BYTES];
            channel.input().readFully(secret);
            channel.output().writeBoolean(true);
            channel.output().flush();
            return new Pairing(hub.isEmpty() ? address : hub, port, secret, null, false);
        } catch (ChannelService.VersionException e) {
            throw new PairingException(Problem.OUTDATED, e);
        } catch (IOException e) {
            throw new PairingException(Problem.WRONG_CODE, e);
        }
    }
}
