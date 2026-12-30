package services.network;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.List;

/// Connects to a server on the internet the way this computer's browser does: through the proxy the
/// system names, and trusting the certificates the system trusts.
public final class TLSService {
    /// Where Windows and macOS keep the certificates a workplace adds. Other systems have neither.
    private static final List<String> SYSTEM_STORES = List.of("Windows-ROOT", "KeychainStore-ROOT", "KeychainStore");
    private static final int MAX_ANSWER_BYTES = 16 * 1024;

    private TLSService() {
    }

    /// Takes an https address, or an http one for a server on this computer. The timeout is in
    /// milliseconds and stays set on the socket.
    public static Socket connect(URI server, int timeout) throws IOException {
        boolean isSecure = server.getScheme().equals("https");
        int port = server.getPort() > 0 ? server.getPort() : isSecure ? 443 : 80;
        if (!isSecure) return reach(server, port, timeout);
        try {
            return secure((SSLSocketFactory) SSLSocketFactory.getDefault(), server, port, timeout);
        } catch (SSLException e) {
            for (String name : SYSTEM_STORES) {
                SSLSocketFactory factory = trusting(name);
                if (factory == null) continue;
                try {
                    return secure(factory, server, port, timeout);
                } catch (SSLException other) {
                    e.addSuppressed(other);
                }
            }
            throw e;
        }
    }

    private static Socket secure(SSLSocketFactory factory, URI server, int port, int timeout) throws IOException {
        Socket plain = reach(server, port, timeout);
        try {
            SSLSocket socket = (SSLSocket) factory.createSocket(plain, server.getHost(), port, true);
            SSLParameters checks = socket.getSSLParameters();
            checks.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(checks);
            socket.startHandshake();
            return socket;
        } catch (IOException | RuntimeException e) {
            plain.close();
            throw e;
        }
    }

    /// Returns null where the system has no such store.
    private static SSLSocketFactory trusting(String name) {
        try {
            KeyStore store = KeyStore.getInstance(name);
            store.load(null, null);
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trust.getTrustManagers(), null);
            return context.getSocketFactory();
        } catch (GeneralSecurityException | IOException e) {
            return null;
        }
    }

    private static Socket reach(URI server, int port, int timeout) throws IOException {
        IOException problem = new IOException("No way to the internet");
        for (Proxy proxy : ProxySelector.getDefault().select(server)) {
            Socket socket = new Socket(proxy.type() == Proxy.Type.SOCKS ? proxy : Proxy.NO_PROXY);
            try {
                socket.setSoTimeout(timeout);
                socket.setTcpNoDelay(true);
                if (proxy.type() == Proxy.Type.HTTP) {
                    InetSocketAddress address = (InetSocketAddress) proxy.address();
                    socket.connect(new InetSocketAddress(address.getHostString(), address.getPort()), timeout);
                    tunnel(socket, server.getHost() + ":" + port);
                } else {
                    socket.connect(proxy.type() == Proxy.Type.SOCKS
                            ? InetSocketAddress.createUnresolved(server.getHost(), port)
                            : new InetSocketAddress(server.getHost(), port), timeout);
                }
                return socket;
            } catch (IOException e) {
                socket.close();
                problem = e;
            }
        }
        throw problem;
    }

    private static void tunnel(Socket socket, String target) throws IOException {
        socket.getOutputStream().write(("CONNECT " + target + " HTTP/1.1\r\nHost: " + target + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
        String answer = readHead(socket);
        if (!answer.matches("(?s)HTTP/1\\.[01] 200.*")) {
            throw new IOException("The proxy refused: " + answer.split("\r\n", 2)[0]);
        }
    }

    /// Reads an HTTP answer up to its body and not a byte further, because what follows is another protocol.
    public static String readHead(Socket socket) throws IOException {
        StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            int value = socket.getInputStream().read();
            if (value < 0 || head.length() > MAX_ANSWER_BYTES) throw new IOException("The server gave no proper answer");
            head.append((char) value);
        }
        return head.toString();
    }
}
