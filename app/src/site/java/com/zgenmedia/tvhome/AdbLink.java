package com.zgenmedia.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;

import org.bouncycastle.asn1.ASN1EncodableVector;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DERNull;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x509.TBSCertificate;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;

/**
 * Phone TV's connection to the debugging service of the TV it is running on (the address is
 * always this device, never another). Two ways in: network debugging, which older TVs, the
 * Shield and Fire TV have (the TV asks "Allow debugging?" the first time), and Wireless
 * debugging on Android 11 and later, paired once with the six digits the TV shows.
 *
 * Only the site edition has this class. Everything it does once connected is in
 * {@link SelfSetup#apply}.
 */
public final class AdbLink extends AbsAdbConnectionManager {
    private static final int NETWORK_DEBUGGING = 5555;
    private final PrivateKey key;
    private final Certificate certificate;

    private AdbLink(Context c) throws Exception {
        // One identity, kept, so the TV knows Phone TV again without another code.
        File dir = c.getNoBackupFilesDir(), keyFile = new File(dir, "setup_key.pk8"), certFile = new File(dir, "setup_cert.der");
        PrivateKey k = null;
        Certificate cert = null;
        try {
            if (keyFile.length() > 0 && certFile.length() > 0) {
                k = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(read(keyFile)));
                cert = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(read(certFile)));
            }
        } catch (Exception damaged) { k = null; cert = null; }
        if (k == null || cert == null) {
            KeyPairGenerator maker = KeyPairGenerator.getInstance("RSA");
            maker.initialize(2048);
            KeyPair pair = maker.generateKeyPair();
            k = pair.getPrivate();
            cert = selfSigned(pair);
            try (FileOutputStream out = new FileOutputStream(keyFile)) { out.write(k.getEncoded()); }
            try (FileOutputStream out = new FileOutputStream(certFile)) { out.write(cert.getEncoded()); }
        }
        key = k;
        certificate = cert;
    }

    private static byte[] read(File f) throws IOException {
        try (InputStream in = new java.io.FileInputStream(f)) { return Http.readAll(in); }
    }

    /** A certificate naming Phone TV, signed with its own key: all the TV's debugging asks for. */
    static Certificate selfSigned(KeyPair pair) throws Exception {
        long now = System.currentTimeMillis();
        X500Name name = new X500Name("CN=Phone TV");
        AlgorithmIdentifier how = new AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE);
        V3TBSCertificateGenerator g = new V3TBSCertificateGenerator();
        g.setSerialNumber(new ASN1Integer(BigInteger.valueOf(now)));
        g.setIssuer(name);
        g.setSubject(name);
        g.setStartDate(new Time(new Date(now - 86_400_000L)));
        g.setEndDate(new Time(new Date(now + 25L * 365 * 86_400_000L)));
        g.setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(pair.getPublic().getEncoded()));
        g.setSignature(how);
        TBSCertificate body = g.generateTBSCertificate();
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(body.getEncoded("DER"));
        ASN1EncodableVector parts = new ASN1EncodableVector();
        parts.add(body);
        parts.add(how);
        parts.add(new DERBitString(signer.sign()));
        return CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(new DERSequence(parts).getEncoded("DER")));
    }

    @Override protected PrivateKey getPrivateKey() { return key; }
    @Override protected Certificate getCertificate() { return certificate; }
    @Override protected String getDeviceName() { return "Phone TV"; }

    /** See {@link SelfSetup#run}. */
    public static String setUp(Context c, int pairPort, String pairCode, SelfSetup.Progress progress) throws Exception {
        try (AdbLink link = new AdbLink(c)) {
            link.setApi(Build.VERSION.SDK_INT);
            link.setTimeout(15, TimeUnit.SECONDS);
            if (pairCode != null && !pairCode.trim().isEmpty()) {
                if (Build.VERSION.SDK_INT < 30) return "This TV's Android has no pairing code. Switch on network (ADB) debugging in Developer options instead, then try again.";
                if (progress != null) progress.at("pair");
                int port = pairPort > 0 ? pairPort : find(c, "_adb-tls-pairing._tcp", 8000);
                if (port <= 0) return "Phone TV couldn't see the pairing popup. Keep \"Pair device with pairing code\" open on the TV and send the code again, with the port shown under it.";
                openPairing();
                boolean paired;
                try { paired = link.pair(port, pairCode.replaceAll("\\D", "")); }
                catch (Exception e) { return "Pairing didn't go through (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + "). Check the code: it changes each time the popup is opened."; }
                if (!paired) return "The TV refused that code. It changes each time the popup is opened.";
            }
            if (progress != null) progress.at("connect");
            boolean connected;
            try {
                if (open(NETWORK_DEBUGGING)) {
                    // The first time, the TV asks "Allow debugging?" and waits for the remote.
                    if (progress != null) progress.at("allow-on-tv");
                    link.setTimeout(90, TimeUnit.SECONDS);
                    connected = link.connect(NETWORK_DEBUGGING);
                    link.setTimeout(15, TimeUnit.SECONDS);
                } else {
                    connected = link.autoConnect(c, 15_000);
                }
            } catch (AdbPairingRequiredException e) {
                return SelfSetup.NEEDS_CODE;
            } catch (IOException e) {
                return pairCode == null ? SelfSetup.NEEDS_CODE : "Paired, but the TV's debugging didn't answer. Is Wireless debugging still switched on?";
            }
            if (!connected) return pairCode == null ? SelfSetup.NEEDS_CODE : "Paired, but the TV's debugging didn't answer. Is Wireless debugging still switched on?";
            String pkg = c.getPackageName();
            String service = new ComponentName(c, HomeKeeperService.class).flattenToString();
            String home = new ComponentName(c, HomeActivity.class).flattenToShortString();
            return SelfSetup.apply(command -> link.shell(command), pkg, service, home, progress);
        }
    }

    /** Pairing reads one value out of the secure session through a part of Android that apps aren't shown by default. */
    private static void openPairing() {
        if (Build.VERSION.SDK_INT < 28) return;
        try { org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("Lcom/android/org/conscrypt/"); }
        catch (Throwable notOnThisAndroid) { /* pairing says so itself if it can't go on */ }
    }

    private static boolean open(int port) {
        try (Socket s = new Socket()) { s.connect(new InetSocketAddress("127.0.0.1", port), 400); return true; }
        catch (IOException closed) { return false; }
    }

    /** The port a service of this kind is offering on this device, or 0 when none shows up in time. */
    private static int find(Context c, String type, long waitMs) {
        final NsdManager nsd = (NsdManager) c.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return 0;
        final int[] port = {0};
        final CountDownLatch done = new CountDownLatch(1);
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int code) { done.countDown(); }
            @Override public void onStopDiscoveryFailed(String t, int code) { }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onServiceLost(NsdServiceInfo info) { }
            @Override public void onServiceFound(NsdServiceInfo info) {
                try {
                    nsd.resolveService(info, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo i, int code) { }
                        @Override public void onServiceResolved(NsdServiceInfo i) {
                            // Only this TV's own popup: another device pairing on the same network is not ours to answer.
                            if (i.getHost() != null && (i.getHost().isLoopbackAddress() || SetupTransfer.localAddress().equals(i.getHost().getHostAddress()))) {
                                port[0] = i.getPort();
                                done.countDown();
                            }
                        }
                    });
                } catch (RuntimeException busy) { /* one answer at a time on older Android; the next one gets through */ }
            }
        };
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener);
            done.await(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException noNetwork) {
            return 0;
        } finally {
            try { nsd.stopServiceDiscovery(listener); } catch (RuntimeException neverStarted) { /* nothing to stop */ }
        }
        return port[0];
    }

    /** One command, and what it printed. A command the TV never answers is given up on after twenty seconds. */
    private String shell(final String command) throws Exception {
        final String[] out = {null};
        final Exception[] problem = {null};
        Thread t = new Thread(() -> {
            StringBuilder said = new StringBuilder();
            try (AdbStream stream = openStream("shell:" + command)) {
                InputStream in = stream.openInputStream();
                byte[] buf = new byte[1024];
                try { for (int n; (n = in.read(buf)) >= 0; ) said.append(new String(buf, 0, n, StandardCharsets.UTF_8)); }
                catch (IOException end) { /* the library reports the normal end of a command this way */ }
                out[0] = said.toString();
            } catch (Exception e) { problem[0] = e; }
        }, "phonetv-setup-shell");
        t.setDaemon(true);
        t.start();
        t.join(20_000);
        if (t.isAlive()) { t.interrupt(); throw new IOException("no answer to: " + command); }
        if (problem[0] != null) throw problem[0];
        return out[0] == null ? "" : out[0];
    }
}
