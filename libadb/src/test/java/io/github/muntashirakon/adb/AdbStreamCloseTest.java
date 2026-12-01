// SPDX-License-Identifier: GPL-3.0-or-later OR Apache-2.0

package io.github.muntashirakon.adb;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Regression tests for AdbStream, AdbInputStream, and AdbConnection peer-CLSE / EOF semantics.
 */
public class AdbStreamCloseTest {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @After
    public void tearDown() {
        executor.shutdownNow();
    }

    @Test
    public void peerCloseAfterDataIsConsumedIsEof() throws Exception {
        AdbStream stream = newStream();
        stream.addPayload("hello".getBytes(StandardCharsets.UTF_8));
        assertEquals(5, read(stream));
        stream.notifyClose(true);
        assertEquals(-1, read(stream));
    }

    @Test
    public void peerCloseBeforeDataIsConsumedDeliversDataThenEof() throws Exception {
        AdbStream stream = newStream();
        stream.addPayload("hi".getBytes(StandardCharsets.UTF_8));
        stream.notifyClose(true);
        assertEquals(2, read(stream));
        assertEquals(-1, read(stream));
    }

    @Test
    public void peerCloseWhileReadBufferStillHasRemainingBytesDrainsBufferCompletely() throws Exception {
        AdbStream stream = newStream();
        stream.addPayload("2000\n".getBytes(StandardCharsets.UTF_8));
        AdbInputStream input = stream.openInputStream();

        byte[] firstTwo = new byte[2];
        assertEquals(2, input.read(firstTwo, 0, 2));
        assertEquals("20", new String(firstTwo, StandardCharsets.UTF_8));

        // Peer CLSE arrives while "00\n" is in mReadBuffer and mReadQueue is empty
        stream.notifyClose(true);

        ByteArrayOutputStream rest = new ByteArrayOutputStream();
        byte[] buf = new byte[8];
        int n;
        while ((n = input.read(buf, 0, buf.length)) != -1) {
            rest.write(buf, 0, n);
        }
        assertEquals("00\n", rest.toString(StandardCharsets.UTF_8.name()));
    }

    @Test
    public void singleByteReadMasks0xFFWithoutFalseEof() throws Exception {
        AdbStream stream = newStream();
        stream.addPayload(new byte[]{(byte) 0xFF, 0x00, 0x42});
        stream.notifyClose(true);
        AdbInputStream input = stream.openInputStream();

        assertEquals(0xFF, input.read());
        assertEquals(0x00, input.read());
        assertEquals(0x42, input.read());
        assertEquals(-1, input.read());
    }

    @Test
    public void readingAfterLocalCloseIsAnError() throws Exception {
        AdbStream stream = newStream();
        stream.notifyClose(false);
        try {
            stream.read(new byte[8], 0, 8);
            fail("expected IOException");
        } catch (IOException expected) {
            // closed on our side
        }
    }

    @Test
    public void loopbackAdbConnectionHandlesFastShortCommandAndImmediatePeerClse() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        java.security.KeyPair jkp = kpg.generateKeyPair();
        PrivateKey priv = jkp.getPrivate();
        // Minimal self-signed dummy cert is not needed for non-TLS loopback CNXN
        Certificate cert = new DummyCert(jkp.getPublic());

        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            AtomicBoolean serverError = new AtomicBoolean(false);

            Thread serverThread = new Thread(() -> {
                try (Socket client = server.accept()) {
                    InputStream in = client.getInputStream();
                    OutputStream out = client.getOutputStream();

                    // 1. Read CNXN
                    AdbProtocol.Message cnxn = AdbProtocol.Message.parse(in, AdbProtocol.A_VERSION_SKIP_CHECKSUM, AdbProtocol.MAX_PAYLOAD_V3);
                    assertEquals(AdbProtocol.A_CNXN, cnxn.command);
                    out.write(AdbProtocol.generateMessage(
                            AdbProtocol.A_CNXN,
                            AdbProtocol.A_VERSION_SKIP_CHECKSUM,
                            AdbProtocol.MAX_PAYLOAD_V3,
                            "device::\0".getBytes(StandardCharsets.UTF_8)
                    ));
                    out.flush();

                    // 2. Read OPEN
                    AdbProtocol.Message open = AdbProtocol.Message.parse(in, AdbProtocol.A_VERSION_SKIP_CHECKSUM, AdbProtocol.MAX_PAYLOAD_V3);
                    assertEquals(AdbProtocol.A_OPEN, open.command);
                    int clientLocalId = open.arg0;
                    int serverRemoteId = 42;

                    // Immediately send OKAY + WRTE("2000\n") + CLSE back-to-back
                    out.write(AdbProtocol.generateReady(serverRemoteId, clientLocalId));
                    out.write(AdbProtocol.generateWrite(serverRemoteId, clientLocalId, "2000\n".getBytes(StandardCharsets.UTF_8), 0, 5));
                    out.write(AdbProtocol.generateClose(serverRemoteId, clientLocalId));
                    out.flush();

                    Thread.sleep(200);
                } catch (Throwable t) {
                    serverError.set(true);
                }
            });
            serverThread.start();

            try (AdbConnection conn = AdbConnection.create("127.0.0.1", port, priv, cert, 35)) {
                assertTrue(conn.connect(5, TimeUnit.SECONDS, false));
                AdbStream stream = conn.open("shell:id -u");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[64];
                int n;
                try (InputStream is = stream.openInputStream()) {
                    while ((n = is.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                }
                assertEquals("2000\n", out.toString(StandardCharsets.UTF_8.name()));
            }
            serverThread.join(2000);
            assertFalse(serverError.get());
        }
    }

    private int read(AdbStream stream) throws Exception {
        Future<Integer> result = executor.submit(() -> stream.read(new byte[64], 0, 64));
        return result.get(2, TimeUnit.SECONDS);
    }

    private static AdbStream newStream() throws Exception {
        Field unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        AdbStream stream = (AdbStream) unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, AdbStream.class);
        set(stream, "mReadQueue", new ConcurrentLinkedQueue<byte[]>());
        set(stream, "mReadBuffer", ByteBuffer.allocate(4096).flip());
        set(stream, "mWriteReady", new AtomicBoolean(false));
        return stream;
    }

    private static void set(AdbStream stream, String name, Object value) throws Exception {
        Field field = AdbStream.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(stream, value);
    }

    private static final class DummyCert extends Certificate {
        private final java.security.PublicKey pub;

        DummyCert(java.security.PublicKey pub) {
            super("X.509");
            this.pub = pub;
        }

        @Override
        public byte[] getEncoded() {
            return pub.getEncoded();
        }

        @Override
        public void verify(java.security.PublicKey key) {
        }

        @Override
        public void verify(java.security.PublicKey key, String sigProvider) {
        }

        @Override
        public String toString() {
            return "DummyCert";
        }

        @Override
        public java.security.PublicKey getPublicKey() {
            return pub;
        }
    }
}
