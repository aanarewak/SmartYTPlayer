package com.scanpro.smartyt.core;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import com.scanpro.smartyt.R;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

public final class TrustedSsl {
    private static final String TAG = "TrustedSsl";

    private static final int[] RAW_CA_IDS = new int[] {
        R.raw.ca_smartyt_01,
        R.raw.ca_smartyt_02,
        R.raw.ca_smartyt_03,
        R.raw.ca_smartyt_04,
        R.raw.ca_smartyt_05,
        R.raw.ca_smartyt_06,
        R.raw.ca_smartyt_07,
        R.raw.ca_smartyt_08,
        R.raw.ca_smartyt_09
    };

    private static boolean initialized = false;
    private static volatile SSLSocketFactory socketFactory;
    private static volatile X509TrustManager trustManager;
    private static volatile String status = "not_init";

    private TrustedSsl() {}

    public static synchronized void init(Context context) {
        if (initialized && socketFactory != null && trustManager != null) return;
        if (context == null) return;
        Context appCtx = context.getApplicationContext();
        if (appCtx == null) appCtx = context;
        try {
            TrustManagerFactory sysTmf = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm());
            sysTmf.init((KeyStore) null);
            X509TrustManager sysTm = findX509(sysTmf);

            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            int idx = 0;
            for (int resId : RAW_CA_IDS) {
                InputStream is = null;
                try {
                    is = appCtx.getResources().openRawResource(resId);
                    for (Certificate cert : cf.generateCertificates(is)) {
                        ks.setCertificateEntry("smartyt_ca_" + (idx++), cert);
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Skip CA resId=" + resId + ": " + e.getMessage());
                } finally {
                    if (is != null) {
                        try { is.close(); } catch (IOException ignored) {}
                    }
                }
            }

            X509TrustManager bunTm = null;
            if (idx > 0) {
                TrustManagerFactory bunTmf = TrustManagerFactory.getInstance(
                        TrustManagerFactory.getDefaultAlgorithm());
                bunTmf.init(ks);
                bunTm = findX509(bunTmf);
            }

            X509TrustManager composite = new CompositeTrustManager(sysTm, bunTm);
            SSLContext sslContext = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN
                    && Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1)
                    ? SSLContext.getInstance("TLSv1.2")
                    : SSLContext.getInstance("TLS");
            sslContext.init(null, new TrustManager[] { composite }, new SecureRandom());
            SSLSocketFactory factory = new Tls12SocketFactory(sslContext.getSocketFactory());

            trustManager = composite;
            socketFactory = factory;
            HttpsURLConnection.setDefaultSSLSocketFactory(factory);
            HttpClientProvider.resetClient();

            initialized = true;
            status = idx > 0 ? ("ok:" + idx) : "no_ca";
            Log.i(TAG, "TrustedSsl aktif (" + status + ").");
        } catch (Exception e) {
            status = "err:" + e.getClass().getSimpleName();
            Log.e(TAG, "Gagal init TrustedSsl", e);
        }
    }

    public static SSLSocketFactory getSocketFactory() {
        return socketFactory;
    }

    public static X509TrustManager getTrustManager() {
        return trustManager;
    }

    public static String getStatus() {
        return status;
    }

    public static String diagIfSsl(String msg) {
        if (msg == null) return "";
        String lower = msg.toLowerCase(Locale.US);
        if (lower.contains("certpath") || lower.contains("trust anchor")
                || lower.contains("ssl") || lower.contains("certificate")
                || lower.contains("handshake")) {
            return " [API=" + Build.VERSION.SDK_INT + " SSL=" + status + "]";
        }
        return "";
    }

    private static X509TrustManager findX509(TrustManagerFactory tmf) {
        if (tmf == null) return null;
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager) {
                return (X509TrustManager) tm;
            }
        }
        return null;
    }

    public static final class CompositeTrustManager implements X509TrustManager {
        private final X509TrustManager systemTm;
        private final X509TrustManager bundledTm;

        CompositeTrustManager(X509TrustManager systemTm, X509TrustManager bundledTm) {
            this.systemTm = systemTm;
            this.bundledTm = bundledTm;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (systemTm != null) {
                systemTm.checkClientTrusted(chain, authType);
            } else {
                throw new CertificateException("No system TrustManager");
            }
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            CertificateException firstErr = null;
            if (systemTm != null) {
                try {
                    systemTm.checkServerTrusted(chain, authType);
                    return;
                } catch (CertificateException e) {
                    firstErr = e;
                }
            }
            if (bundledTm != null) {
                try {
                    bundledTm.checkServerTrusted(chain, authType);
                    return;
                } catch (CertificateException e) {
                    if (firstErr != null) {
                        Log.w(TAG, "System=" + firstErr.getMessage() + " | Bundled=" + e.getMessage());
                    }
                    throw e;
                }
            }
            if (firstErr != null) throw firstErr;
            throw new CertificateException("No TrustManager available");
        }

        @SuppressWarnings("unused")
        public List<X509Certificate> checkServerTrusted(X509Certificate[] chain, String authType, String host)
                throws CertificateException {
            checkServerTrusted(chain, authType);
            return Arrays.asList(chain);
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            List<X509Certificate> all = new ArrayList<X509Certificate>();
            if (systemTm != null) {
                X509Certificate[] sys = systemTm.getAcceptedIssuers();
                if (sys != null) all.addAll(Arrays.asList(sys));
            }
            if (bundledTm != null) {
                X509Certificate[] bun = bundledTm.getAcceptedIssuers();
                if (bun != null) all.addAll(Arrays.asList(bun));
            }
            return all.toArray(new X509Certificate[0]);
        }
    }

    private static final class Tls12SocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;

        Tls12SocketFactory(SSLSocketFactory delegate) {
            this.delegate = delegate;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        @Override public Socket createSocket() throws IOException { return enableTls12(delegate.createSocket()); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return enableTls12(delegate.createSocket(s, host, port, autoClose));
        }
        @Override public Socket createSocket(String host, int port) throws IOException, UnknownHostException {
            return enableTls12(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException, UnknownHostException {
            return enableTls12(delegate.createSocket(host, port, localHost, localPort));
        }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return enableTls12(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return enableTls12(delegate.createSocket(address, port, localAddress, localPort));
        }

        private Socket enableTls12(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ssl = (SSLSocket) s;
                String[] supported = ssl.getSupportedProtocols();
                String[] enabled = ssl.getEnabledProtocols();
                if (supported != null && enabled != null) {
                    boolean supports12 = false;
                    for (String p : supported) { if ("TLSv1.2".equals(p)) { supports12 = true; break; } }
                    boolean already12 = false;
                    for (String p : enabled) { if ("TLSv1.2".equals(p)) { already12 = true; break; } }
                    if (supports12 && !already12) {
                        List<String> next = new ArrayList<String>(Arrays.asList(enabled));
                        next.add("TLSv1.2");
                        ssl.setEnabledProtocols(next.toArray(new String[0]));
                    }
                }
            }
            return s;
        }
    }
}