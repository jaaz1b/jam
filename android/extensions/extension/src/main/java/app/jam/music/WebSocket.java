package app.jam.music;

import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** The client side of a WebSocket (RFC 6455), text messages only. One thread reads, any thread sends. */
final class WebSocket {
    private static final int LONGEST = 4 << 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private volatile int closeCode;

    /** Connects to ws://host[:port]/path or wss://; the other side's certificate must be for that host. */
    WebSocket(URI address) throws IOException {
        boolean secure = "wss".equals(address.getScheme());
        int port = address.getPort() > 0 ? address.getPort() : secure ? 443 : 80;
        Socket plain = new Socket();
        plain.connect(new InetSocketAddress(address.getHost(), port), 10_000);
        plain.setSoTimeout(15_000);
        plain.setTcpNoDelay(true);
        try {
            if (secure) {
                SSLSocket safe = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, address.getHost(), port, true);
                SSLParameters rules = safe.getSSLParameters();
                rules.setEndpointIdentificationAlgorithm("HTTPS");
                safe.setSSLParameters(rules);
                safe.startHandshake();
                plain = safe;
            }
            socket = plain;
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = socket.getOutputStream();
            greet(address);
            socket.setSoTimeout(0);
        } catch (IOException | RuntimeException e) {
            plain.close();
            throw e;
        }
    }

    private void greet(URI address) throws IOException {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        String key = Base64.encodeToString(nonce, Base64.NO_WRAP);
        String path = address.getRawPath().isEmpty() ? "/" : address.getRawPath();
        if (address.getRawQuery() != null) path += "?" + address.getRawQuery();
        out.write(("GET " + path + " HTTP/1.1\r\nHost: " + address.getAuthority() + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\nSec-WebSocket-Version: 13\r\nUser-Agent: " + Http.AGENT + "\r\n\r\n").getBytes("US-ASCII"));
        out.flush();
        String status = line();
        if (!status.matches("HTTP/1\\.1 101\\b.*")) throw new IOException("no WebSocket: " + status);
        String accepted = "";
        for (String header = line(); !header.isEmpty(); header = line()) {
            int colon = header.indexOf(':');
            if (colon > 0 && header.substring(0, colon).equalsIgnoreCase("Sec-WebSocket-Accept")) accepted = header.substring(colon + 1).trim();
        }
        try {
            byte[] proof = MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("US-ASCII"));
            if (!accepted.equals(Base64.encodeToString(proof, Base64.NO_WRAP))) throw new IOException("not a WebSocket's answer");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private String line() throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c = in.readUnsignedByte(); c != '\n'; c = in.readUnsignedByte()) {
            if (c != '\r') line.append((char) c);
            if (line.length() > 8192) throw new IOException("header too long");
        }
        return line.toString();
    }

    /** The next message; null once the other side closed ({@link #closeCode}). */
    String receive() throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (true) {
            int first = in.readUnsignedByte();
            int second = in.readUnsignedByte();
            long length = second & 0x7F;
            if (length == 126) length = in.readUnsignedShort();
            else if (length == 127) length = in.readLong();
            if (length < 0 || length + message.size() > LONGEST || (second & 0x80) != 0) throw new IOException("bad frame");
            byte[] content = new byte[(int) length];
            in.readFully(content);
            switch (first & 0x0F) {
                case 0:
                case 1:
                    message.write(content);
                    if ((first & 0x80) != 0) return new String(message.toByteArray(), "UTF-8");
                    break;
                case 8:
                    if (content.length >= 2) closeCode = (content[0] & 0xFF) << 8 | content[1] & 0xFF;
                    try {
                        send(8, content);
                    } catch (IOException ignored) {
                        // it is leaving anyway
                    }
                    return null;
                case 9:
                    send(10, content);
                    break;
                default:
                    break;
            }
        }
    }

    void send(String text) throws IOException {
        send(1, text.getBytes("UTF-8"));
    }

    private synchronized void send(int kind, byte[] content) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(content.length + 14);
        frame.write(0x80 | kind);
        if (content.length < 126) {
            frame.write(0x80 | content.length);
        } else if (content.length < 1 << 16) {
            frame.write(0x80 | 126);
            frame.write(content.length >> 8);
            frame.write(content.length);
        } else {
            frame.write(0x80 | 127);
            for (int shift = 56; shift >= 0; shift -= 8) frame.write((int) ((long) content.length >> shift));
        }
        byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        frame.write(mask);
        for (int i = 0; i < content.length; i++) frame.write(content[i] ^ mask[i % 4]);
        out.write(frame.toByteArray());
        out.flush();
    }

    /** Why the other side closed; 0 when it did not say. */
    int closeCode() {
        return closeCode;
    }

    /** Says goodbye and hangs up; a thread waiting in {@link #receive} gets an exception. */
    void close() {
        try {
            send(8, new byte[] {0x03, (byte) 0xE8});
        } catch (IOException ignored) {
            // already gone
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // already gone
        }
    }
}
