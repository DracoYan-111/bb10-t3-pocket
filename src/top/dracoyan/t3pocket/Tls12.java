package top.dracoyan.t3pocket;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.net.ssl.*;

import okhttp3.OkHttpClient;

/** Android 4.3 supports TLS 1.2 but does not enable it by default. */
final class Tls12 extends SSLSocketFactory {
    private final SSLSocketFactory delegate;

    private Tls12(SSLSocketFactory delegate) {
        this.delegate = delegate;
    }

    static void enable(OkHttpClient.Builder client) throws GeneralSecurityException {
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init((KeyStore) null);
        SSLContext context = SSLContext.getInstance("TLSv1.2");
        context.init(null, tm.getTrustManagers(), null);
        client.sslSocketFactory(new Tls12(context.getSocketFactory()), (X509TrustManager) tm.getTrustManagers()[0]);
    }

    private Socket enable(Socket socket) {
        ((SSLSocket) socket).setEnabledProtocols(new String[]{"TLSv1.2"});
        return socket;
    }

    public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
    public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }

    public Socket createSocket(Socket s, String h, int p, boolean close) throws IOException {
        return enable(delegate.createSocket(s, h, p, close));
    }

    public Socket createSocket(String h, int p) throws IOException {
        return enable(delegate.createSocket(h, p));
    }

    public Socket createSocket(String h, int p, InetAddress a, int l) throws IOException {
        return enable(delegate.createSocket(h, p, a, l));
    }

    public Socket createSocket(InetAddress a, int p) throws IOException {
        return enable(delegate.createSocket(a, p));
    }

    public Socket createSocket(InetAddress a, int p, InetAddress b, int l) throws IOException {
        return enable(delegate.createSocket(a, p, b, l));
    }
}
