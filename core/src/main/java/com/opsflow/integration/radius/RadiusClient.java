package com.opsflow.integration.radius;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.PortUnreachableException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * RADIUS PAP 客户端，一次只和一台服务器交换一个 Access-Request。
 * <ul>
 *   <li>RFC 2865：User-Password 用共享密钥 + Request Authenticator 做 MD5 隐藏；响应校验 Response Authenticator；</li>
 *   <li>RFC 3579：请求一律带 Message-Authenticator（HMAC-MD5，放第一个属性）；响应必须带且校验通过，
 *       否则当作无效响应（BlastRADIUS，CVE-2024-3596）。兼容开关只放行「不带」，不放行「算错」。</li>
 * </ul>
 * 只发 UDP、不保存状态；共享密钥和密码只在内存里，不写日志、不出现在结果消息里。
 */
final class RadiusClient {

    static final int ACCESS_REQUEST = 1;
    static final int ACCESS_ACCEPT = 2;
    static final int ACCESS_REJECT = 3;
    static final int ACCESS_CHALLENGE = 11;

    static final int ATTR_USER_NAME = 1;
    static final int ATTR_USER_PASSWORD = 2;
    static final int ATTR_NAS_IP_ADDRESS = 4;
    static final int ATTR_REPLY_MESSAGE = 18;
    static final int ATTR_NAS_IDENTIFIER = 32;
    static final int ATTR_MESSAGE_AUTHENTICATOR = 80;

    static final int MAX_PACKET = 4096;
    private static final int MAX_REPLY_MESSAGE_SHOWN = 200;

    private static final SecureRandom RANDOM = new SecureRandom();

    private RadiusClient() {
    }

    /**
     * 向一台服务器发 Access-Request，超时按设置重发，最晚到 deadlineNanos 为止。
     */
    static RadiusServerResult exchange(RadiusSettings.Server server, RadiusSettings settings,
                                       String username, String password, long deadlineNanos) {
        long start = System.nanoTime();
        String label = server.label();
        InetAddress address;
        try {
            address = InetAddress.getByName(server.getHost().trim());
        } catch (UnknownHostException | RuntimeException e) {
            return new RadiusServerResult(label, RadiusServerResult.Outcome.ERROR, "无法解析服务器地址", elapsed(start));
        }
        byte[] secret = server.getSharedSecret().getBytes(StandardCharsets.UTF_8);
        int id = RANDOM.nextInt(256);
        byte[] requestAuthenticator = new byte[16];
        RANDOM.nextBytes(requestAuthenticator);
        byte[] request;
        try {
            request = buildAccessRequest(id, requestAuthenticator, secret, username, password, settings);
        } catch (GeneralSecurityException | IOException e) {
            return new RadiusServerResult(label, RadiusServerResult.Outcome.ERROR, "组装请求失败: " + e.getClass().getSimpleName(), elapsed(start));
        }

        int attempts = 1 + Math.max(0, settings.getRetries());
        int sent = 0;
        String lastInvalid = null;
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(address, server.getPort());
            for (int attempt = 0; attempt < attempts; attempt++) {
                long now = System.nanoTime();
                if (now >= deadlineNanos) {
                    break;
                }
                long attemptEnd = Math.min(deadlineNanos, now + settings.getTimeoutMs() * 1_000_000L);
                socket.send(new DatagramPacket(request, request.length));
                sent++;
                byte[] buf = new byte[MAX_PACKET];
                while (true) {
                    long remainingMs = (attemptEnd - System.nanoTime()) / 1_000_000L;
                    if (remainingMs <= 0) {
                        break;
                    }
                    socket.setSoTimeout((int) Math.max(1, remainingMs));
                    DatagramPacket in = new DatagramPacket(buf, buf.length);
                    try {
                        socket.receive(in);
                    } catch (SocketTimeoutException e) {
                        break;
                    }
                    Parsed parsed = parseResponse(Arrays.copyOf(in.getData(), in.getLength()), id,
                            requestAuthenticator, secret, settings.isAllowMissingMessageAuthenticator());
                    if (parsed.ignored) {
                        // ID 不对、长度不对：不是这次请求的响应，继续等
                        continue;
                    }
                    if (parsed.invalidReason != null) {
                        // 可能是伪造的包，继续等真正的响应；到时间仍没有合法响应时报这个原因
                        lastInvalid = parsed.invalidReason;
                        continue;
                    }
                    return toResult(label, parsed, elapsed(start));
                }
            }
        } catch (PortUnreachableException e) {
            return new RadiusServerResult(label, RadiusServerResult.Outcome.ERROR,
                    "端口不可达（服务器上没有程序监听这个 UDP 端口）", elapsed(start));
        } catch (IOException | RuntimeException e) {
            return new RadiusServerResult(label, RadiusServerResult.Outcome.ERROR,
                    "网络错误: " + e.getClass().getSimpleName(), elapsed(start));
        }
        if (lastInvalid != null) {
            return new RadiusServerResult(label, RadiusServerResult.Outcome.INVALID_RESPONSE,
                    "响应校验不通过：" + lastInvalid, elapsed(start));
        }
        return new RadiusServerResult(label, RadiusServerResult.Outcome.TIMEOUT,
                settings.getTimeoutMs() + " 毫秒内没有响应（共发送 " + sent + " 次）。请检查地址、端口和防火墙；"
                        + "共享密钥和服务器不一致时，服务器通常直接丢弃请求，也表现为超时；"
                        + "超时比服务器的拒绝延迟（FreeRADIUS reject_delay 默认 1 秒）还短时，密码错误也会表现为超时", elapsed(start));
    }

    private static RadiusServerResult toResult(String label, Parsed parsed, long elapsedMs) {
        String reply = parsed.replyMessage == null ? "" : "；服务器提示：" + parsed.replyMessage;
        switch (parsed.code) {
            case ACCESS_ACCEPT:
                return new RadiusServerResult(label, RadiusServerResult.Outcome.ACCEPT, "认证通过", elapsedMs);
            case ACCESS_REJECT:
                return new RadiusServerResult(label, RadiusServerResult.Outcome.REJECT,
                        "服务器拒绝（用户名或密码错误）" + reply, elapsedMs);
            default:
                return new RadiusServerResult(label, RadiusServerResult.Outcome.CHALLENGE,
                        "服务器要求二次挑战（Access-Challenge），当前版本不支持" + reply, elapsedMs);
        }
    }

    static byte[] buildAccessRequest(int id, byte[] requestAuthenticator, byte[] secret, String username,
                                     String password, RadiusSettings settings) throws GeneralSecurityException, IOException {
        ByteArrayOutputStream attrs = new ByteArrayOutputStream();
        // Message-Authenticator 放第一个属性（BlastRADIUS 缓解建议），先占位 16 个 0
        writeAttribute(attrs, ATTR_MESSAGE_AUTHENTICATOR, new byte[16]);
        writeAttribute(attrs, ATTR_USER_NAME, username.getBytes(StandardCharsets.UTF_8));
        writeAttribute(attrs, ATTR_USER_PASSWORD, hidePassword(password.getBytes(StandardCharsets.UTF_8), secret, requestAuthenticator));
        writeAttribute(attrs, ATTR_NAS_IDENTIFIER, settings.getNasIdentifier().getBytes(StandardCharsets.US_ASCII));
        byte[] nasIp = RadiusSettings.parseIpv4(settings.getNasIpAddress());
        if (nasIp != null) {
            writeAttribute(attrs, ATTR_NAS_IP_ADDRESS, nasIp);
        }
        byte[] a = attrs.toByteArray();
        int length = 20 + a.length;
        if (length > MAX_PACKET) {
            throw new IOException("packet too large");
        }
        byte[] packet = new byte[length];
        packet[0] = (byte) ACCESS_REQUEST;
        packet[1] = (byte) id;
        packet[2] = (byte) (length >> 8);
        packet[3] = (byte) length;
        System.arraycopy(requestAuthenticator, 0, packet, 4, 16);
        System.arraycopy(a, 0, packet, 20, a.length);
        byte[] mac = hmacMd5(secret, packet);
        System.arraycopy(mac, 0, packet, 22, 16);
        return packet;
    }

    private static void writeAttribute(ByteArrayOutputStream out, int type, byte[] value) throws IOException {
        if (value.length > 253) {
            throw new IOException("attribute too long");
        }
        out.write(type);
        out.write(value.length + 2);
        out.write(value);
    }

    /** RFC 2865 5.2：补 0 到 16 的倍数，c1 = p1 ⊕ MD5(S + RA)，ci = pi ⊕ MD5(S + c(i-1)) */
    static byte[] hidePassword(byte[] password, byte[] secret, byte[] requestAuthenticator) throws GeneralSecurityException {
        int len = Math.max(16, (password.length + 15) / 16 * 16);
        byte[] padded = Arrays.copyOf(password, len);
        byte[] out = new byte[len];
        byte[] prev = requestAuthenticator;
        for (int i = 0; i < len; i += 16) {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            md5.update(secret);
            md5.update(prev);
            byte[] b = md5.digest();
            for (int j = 0; j < 16; j++) {
                out[i + j] = (byte) (padded[i + j] ^ b[j]);
            }
            prev = Arrays.copyOfRange(out, i, i + 16);
        }
        Arrays.fill(padded, (byte) 0);
        return out;
    }

    static final class Parsed {
        boolean ignored;
        String invalidReason;
        int code;
        String replyMessage;
    }

    static Parsed parseResponse(byte[] data, int id, byte[] requestAuthenticator, byte[] secret, boolean allowMissingMa) {
        Parsed p = new Parsed();
        if (data.length < 20) {
            p.ignored = true;
            return p;
        }
        int length = ((data[2] & 0xff) << 8) | (data[3] & 0xff);
        if ((data[1] & 0xff) != id || length < 20 || length > data.length) {
            p.ignored = true;
            return p;
        }
        int code = data[0] & 0xff;
        if (code != ACCESS_ACCEPT && code != ACCESS_REJECT && code != ACCESS_CHALLENGE) {
            p.invalidReason = "不认识的响应类型 " + code;
            return p;
        }
        byte[] packet = Arrays.copyOf(data, length);
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            md5.update(packet, 0, 4);
            md5.update(requestAuthenticator);
            md5.update(packet, 20, length - 20);
            md5.update(secret);
            if (!MessageDigest.isEqual(md5.digest(), Arrays.copyOfRange(packet, 4, 20))) {
                p.invalidReason = "Response Authenticator 不正确（共享密钥不一致，或响应被篡改）";
                return p;
            }
            int maOffset = -1;
            for (int pos = 20; pos < length; ) {
                if (pos + 2 > length) {
                    p.invalidReason = "属性格式错误";
                    return p;
                }
                int type = packet[pos] & 0xff;
                int len = packet[pos + 1] & 0xff;
                if (len < 2 || pos + len > length) {
                    p.invalidReason = "属性格式错误";
                    return p;
                }
                if (type == ATTR_MESSAGE_AUTHENTICATOR) {
                    if (len != 18 || maOffset >= 0) {
                        p.invalidReason = "Message-Authenticator 格式错误";
                        return p;
                    }
                    maOffset = pos + 2;
                } else if (type == ATTR_REPLY_MESSAGE && p.replyMessage == null) {
                    p.replyMessage = printable(new String(packet, pos + 2, len - 2, StandardCharsets.UTF_8));
                }
                pos += len;
            }
            if (maOffset < 0) {
                if (!allowMissingMa) {
                    p.invalidReason = "响应不带 Message-Authenticator（BlastRADIUS 防护要求必须带；"
                            + "请在服务器上开启，或在配置里打开兼容开关）";
                    return p;
                }
            } else {
                byte[] copy = packet.clone();
                System.arraycopy(requestAuthenticator, 0, copy, 4, 16);
                Arrays.fill(copy, maOffset, maOffset + 16, (byte) 0);
                if (!MessageDigest.isEqual(hmacMd5(secret, copy), Arrays.copyOfRange(packet, maOffset, maOffset + 16))) {
                    p.invalidReason = "Message-Authenticator 不正确（共享密钥不一致，或响应被篡改）";
                    return p;
                }
            }
        } catch (GeneralSecurityException e) {
            p.invalidReason = "校验失败: " + e.getClass().getSimpleName();
            return p;
        }
        p.code = code;
        return p;
    }

    private static String printable(String s) {
        String cleaned = s.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.length() > MAX_REPLY_MESSAGE_SHOWN ? cleaned.substring(0, MAX_REPLY_MESSAGE_SHOWN) + "…" : cleaned;
    }

    static byte[] hmacMd5(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacMD5");
        mac.init(new SecretKeySpec(key, "HmacMD5"));
        return mac.doFinal(data);
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
