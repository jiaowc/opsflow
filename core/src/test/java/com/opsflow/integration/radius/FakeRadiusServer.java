package com.opsflow.integration.radius;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 测试用 RADIUS 服务器（UDP，只认 Access-Request + PAP）。按 RFC 2865 校验 / 计算 Response Authenticator，
 * 按 RFC 3579 校验 / 计算 Message-Authenticator；可以故意不带、算错，或者不回包、回挑战。
 */
public final class FakeRadiusServer implements AutoCloseable {

    public enum Mode {
        /** 按用户表回 Accept / Reject */
        NORMAL,
        /** 一律回 Access-Challenge */
        CHALLENGE,
        /** 收包但不回 */
        SILENT,
        /** 响应不带 Message-Authenticator */
        NO_MESSAGE_AUTHENTICATOR,
        /** 响应的 Message-Authenticator 算错 */
        BAD_MESSAGE_AUTHENTICATOR,
        /** 响应的 Response Authenticator 算错 */
        BAD_RESPONSE_AUTHENTICATOR,
        /** 先回一个 ID 不对的包，再回正确的 */
        WRONG_ID_FIRST
    }

    static final int ACCESS_REQUEST = 1;
    static final int ACCESS_ACCEPT = 2;
    static final int ACCESS_REJECT = 3;
    static final int ACCESS_CHALLENGE = 11;
    static final int USER_NAME = 1;
    static final int USER_PASSWORD = 2;
    static final int NAS_IP_ADDRESS = 4;
    static final int REPLY_MESSAGE = 18;
    static final int NAS_IDENTIFIER = 32;
    static final int MESSAGE_AUTHENTICATOR = 80;

    private final DatagramSocket socket;
    private final byte[] secret;
    private final Map<String, String> users = new ConcurrentHashMap<>();
    private final Thread thread;
    public volatile Mode mode = Mode.NORMAL;
    public final AtomicInteger requests = new AtomicInteger();
    /** 最近一次请求的属性（按类型，最后一个为准）；请求是否带了正确的 Message-Authenticator */
    volatile Map<Integer, byte[]> lastAttributes;
    volatile boolean lastRequestHadValidMessageAuthenticator;
    volatile boolean lastRequestMessageAuthenticatorFirst;
    volatile String lastPassword;

    public FakeRadiusServer(String secret) throws SocketException {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.socket = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        this.thread = new Thread(this::loop, "fake-radius-" + socket.getLocalPort());
        this.thread.setDaemon(true);
        this.thread.start();
    }

    public int port() {
        return socket.getLocalPort();
    }

    public FakeRadiusServer user(String name, String password) {
        users.put(name, password);
        return this;
    }

    private void loop() {
        byte[] buf = new byte[4096];
        while (!socket.isClosed()) {
            try {
                DatagramPacket in = new DatagramPacket(buf, buf.length);
                socket.receive(in);
                byte[] req = Arrays.copyOf(in.getData(), in.getLength());
                requests.incrementAndGet();
                byte[] resp = handle(req);
                if (resp == null) {
                    continue;
                }
                if (mode == Mode.WRONG_ID_FIRST) {
                    byte[] wrong = resp.clone();
                    wrong[1] = (byte) (wrong[1] + 1);
                    socket.send(new DatagramPacket(wrong, wrong.length, in.getSocketAddress()));
                }
                socket.send(new DatagramPacket(resp, resp.length, in.getSocketAddress()));
            } catch (Exception e) {
                if (socket.isClosed()) {
                    return;
                }
            }
        }
    }

    private byte[] handle(byte[] req) throws Exception {
        if (req.length < 20 || (req[0] & 0xff) != ACCESS_REQUEST) {
            return null;
        }
        int length = ((req[2] & 0xff) << 8) | (req[3] & 0xff);
        byte[] reqAuth = Arrays.copyOfRange(req, 4, 20);
        Map<Integer, byte[]> attrs = new ConcurrentHashMap<>();
        int maOffset = -1;
        boolean maFirst = false;
        for (int p = 20; p + 2 <= length; ) {
            int type = req[p] & 0xff;
            int len = req[p + 1] & 0xff;
            if (len < 2 || p + len > length) {
                return null;
            }
            if (type == MESSAGE_AUTHENTICATOR) {
                maOffset = p + 2;
                maFirst = p == 20;
            }
            attrs.put(type, Arrays.copyOfRange(req, p + 2, p + len));
            p += len;
        }
        lastAttributes = attrs;
        lastRequestMessageAuthenticatorFirst = maFirst;
        boolean maOk = false;
        if (maOffset > 0) {
            byte[] copy = Arrays.copyOf(req, length);
            Arrays.fill(copy, maOffset, maOffset + 16, (byte) 0);
            maOk = MessageDigest.isEqual(hmac(copy), Arrays.copyOfRange(req, maOffset, maOffset + 16));
        }
        lastRequestHadValidMessageAuthenticator = maOk;
        if (!maOk || mode == Mode.SILENT) {
            // 和 FreeRADIUS require_message_authenticator = yes 一样：不带或不对直接丢弃
            return null;
        }
        String user = new String(attrs.getOrDefault(USER_NAME, new byte[0]), StandardCharsets.UTF_8);
        String password = decodePassword(attrs.getOrDefault(USER_PASSWORD, new byte[0]), reqAuth);
        lastPassword = password;
        int code;
        String reply = null;
        if (mode == Mode.CHALLENGE) {
            code = ACCESS_CHALLENGE;
            reply = "Enter OTP";
        } else {
            code = password != null && password.equals(users.get(user)) ? ACCESS_ACCEPT : ACCESS_REJECT;
            if (code == ACCESS_REJECT) {
                reply = "bad password";
            }
        }
        return response(code, req[1], reqAuth, reply);
    }

    private byte[] response(int code, byte id, byte[] reqAuth, String reply) throws Exception {
        ByteArrayOutputStream attrs = new ByteArrayOutputStream();
        int maPos = -1;
        if (mode != Mode.NO_MESSAGE_AUTHENTICATOR) {
            maPos = attrs.size();
            attrs.write(MESSAGE_AUTHENTICATOR);
            attrs.write(18);
            attrs.write(new byte[16]);
        }
        if (reply != null) {
            byte[] r = reply.getBytes(StandardCharsets.UTF_8);
            attrs.write(REPLY_MESSAGE);
            attrs.write(r.length + 2);
            attrs.write(r);
        }
        byte[] a = attrs.toByteArray();
        int length = 20 + a.length;
        byte[] pkt = new byte[length];
        pkt[0] = (byte) code;
        pkt[1] = id;
        pkt[2] = (byte) (length >> 8);
        pkt[3] = (byte) length;
        System.arraycopy(reqAuth, 0, pkt, 4, 16);
        System.arraycopy(a, 0, pkt, 20, a.length);
        if (maPos >= 0) {
            // RFC 3579：响应的 Message-Authenticator 用请求的 Authenticator 计算
            byte[] mac = hmac(pkt);
            if (mode == Mode.BAD_MESSAGE_AUTHENTICATOR) {
                mac[0] ^= 1;
            }
            System.arraycopy(mac, 0, pkt, 20 + maPos + 2, 16);
        }
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        md5.update(pkt);
        md5.update(secret);
        byte[] respAuth = md5.digest();
        if (mode == Mode.BAD_RESPONSE_AUTHENTICATOR) {
            respAuth[0] ^= 1;
        }
        System.arraycopy(respAuth, 0, pkt, 4, 16);
        return pkt;
    }

    private String decodePassword(byte[] enc, byte[] reqAuth) throws Exception {
        if (enc.length == 0 || enc.length % 16 != 0) {
            return null;
        }
        byte[] out = new byte[enc.length];
        byte[] prev = reqAuth;
        for (int i = 0; i < enc.length; i += 16) {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            md5.update(secret);
            md5.update(prev);
            byte[] b = md5.digest();
            for (int j = 0; j < 16; j++) {
                out[i + j] = (byte) (enc[i + j] ^ b[j]);
            }
            prev = Arrays.copyOfRange(enc, i, i + 16);
        }
        int end = out.length;
        while (end > 0 && out[end - 1] == 0) {
            end--;
        }
        return new String(out, 0, end, StandardCharsets.UTF_8);
    }

    private byte[] hmac(byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacMD5");
        mac.init(new SecretKeySpec(secret, "HmacMD5"));
        return mac.doFinal(data);
    }

    @Override
    public void close() {
        socket.close();
    }
}
