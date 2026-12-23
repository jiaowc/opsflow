package com.opsflow.integration.radius;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PAP 客户端：RFC 2865（User-Password 隐藏、Response Authenticator）+ RFC 3579（Message-Authenticator，防 BlastRADIUS）。
 */
class RadiusAuthenticatorTest {

    private static final String SECRET = "s3cret-0123456789abcdef";

    private FakeRadiusServer primary;
    private FakeRadiusServer backup;
    private final RadiusAuthenticator authenticator = new RadiusAuthenticator();

    @BeforeEach
    void setUp() throws Exception {
        primary = new FakeRadiusServer(SECRET).user("alice", "alice-pass").user("bob", "pw123456");
        backup = new FakeRadiusServer(SECRET).user("alice", "alice-pass");
    }

    @AfterEach
    void tearDown() {
        primary.close();
        backup.close();
    }

    private RadiusSettings settings(FakeRadiusServer... servers) {
        RadiusSettings s = new RadiusSettings();
        s.setEnabled(true);
        s.setTimeoutMs(500);
        s.setRetries(0);
        for (FakeRadiusServer server : servers) {
            s.getServers().add(new RadiusSettings.Server("127.0.0.1", server.port(), SECRET));
        }
        return s;
    }

    @Test
    void acceptReturnsTheServerThatAccepted() throws Exception {
        assertEquals("127.0.0.1:" + primary.port(), authenticator.authenticate(settings(primary), "alice", "alice-pass"));
        assertEquals("alice-pass", primary.lastPassword, "User-Password 按 RFC 2865 隐藏后服务器能还原");
    }

    @Test
    void requestCarriesMessageAuthenticatorFirstAndNasIdentifier() throws Exception {
        RadiusSettings s = settings(primary);
        s.setNasIdentifier("opsflow-test");
        s.setNasIpAddress("10.1.2.3");
        authenticator.authenticate(s, "alice", "alice-pass");
        assertTrue(primary.lastRequestHadValidMessageAuthenticator);
        assertTrue(primary.lastRequestMessageAuthenticatorFirst, "BlastRADIUS 建议 Message-Authenticator 放第一个属性");
        assertArrayEquals("opsflow-test".getBytes(StandardCharsets.UTF_8),
                primary.lastAttributes.get(FakeRadiusServer.NAS_IDENTIFIER));
        assertArrayEquals(new byte[]{10, 1, 2, 3}, primary.lastAttributes.get(FakeRadiusServer.NAS_IP_ADDRESS));
        assertArrayEquals("alice".getBytes(StandardCharsets.UTF_8), primary.lastAttributes.get(FakeRadiusServer.USER_NAME));
    }

    @Test
    void longPasswordWithOtpSuffixIsSentWhole() throws Exception {
        // 「密码 + 动态码」拼在一起，超过 16 字节要分多块隐藏
        primary.user("carol", "a-long-password-123456");
        authenticator.authenticate(settings(primary), "carol", "a-long-password-123456");
        assertEquals("a-long-password-123456", primary.lastPassword);
    }

    @Test
    void rejectIsBadCredentialsAndDoesNotTryTheBackup() {
        RadiusAuthException e = assertThrows(RadiusAuthException.class,
                () -> authenticator.authenticate(settings(primary, backup), "alice", "wrong"));
        assertEquals(RadiusAuthException.Reason.BAD_CREDENTIALS, e.getReason());
        assertEquals(0, backup.requests.get(), "收到明确的 Access-Reject 不再试下一台");
    }

    @Test
    void challengeIsReportedAsUnsupported() {
        primary.mode = FakeRadiusServer.Mode.CHALLENGE;
        RadiusAuthException e = assertThrows(RadiusAuthException.class,
                () -> authenticator.authenticate(settings(primary), "alice", "alice-pass"));
        assertEquals(RadiusAuthException.Reason.CHALLENGE, e.getReason());
    }

    @Test
    void timeoutFallsBackToTheNextServer() throws Exception {
        primary.mode = FakeRadiusServer.Mode.SILENT;
        assertEquals("127.0.0.1:" + backup.port(), authenticator.authenticate(settings(primary, backup), "alice", "alice-pass"));
        assertEquals(1, primary.requests.get());
    }

    @Test
    void retriesResendBeforeGivingUp() {
        primary.mode = FakeRadiusServer.Mode.SILENT;
        RadiusSettings s = settings(primary);
        s.setRetries(2);
        RadiusAuthException e = assertThrows(RadiusAuthException.class, () -> authenticator.authenticate(s, "alice", "alice-pass"));
        assertEquals(RadiusAuthException.Reason.UNAVAILABLE, e.getReason());
        assertEquals(3, primary.requests.get());
    }

    @Test
    void responseWithoutMessageAuthenticatorIsRejectedByDefault() throws Exception {
        primary.mode = FakeRadiusServer.Mode.NO_MESSAGE_AUTHENTICATOR;
        RadiusAuthException e = assertThrows(RadiusAuthException.class,
                () -> authenticator.authenticate(settings(primary), "alice", "alice-pass"));
        assertEquals(RadiusAuthException.Reason.UNAVAILABLE, e.getReason());
        assertTrue(e.getMessage().contains("Message-Authenticator"), e.getMessage());

        // 兼容开关打开后接受（仍校验 Response Authenticator）
        RadiusSettings lax = settings(primary);
        lax.setAllowMissingMessageAuthenticator(true);
        assertEquals("127.0.0.1:" + primary.port(), authenticator.authenticate(lax, "alice", "alice-pass"));
    }

    @Test
    void badMessageAuthenticatorIsAlwaysRejected() {
        primary.mode = FakeRadiusServer.Mode.BAD_MESSAGE_AUTHENTICATOR;
        RadiusSettings lax = settings(primary);
        lax.setAllowMissingMessageAuthenticator(true);
        RadiusAuthException e = assertThrows(RadiusAuthException.class, () -> authenticator.authenticate(lax, "alice", "alice-pass"));
        assertEquals(RadiusAuthException.Reason.UNAVAILABLE, e.getReason());
    }

    @Test
    void badResponseAuthenticatorIsRejected() {
        primary.mode = FakeRadiusServer.Mode.BAD_RESPONSE_AUTHENTICATOR;
        RadiusAuthException e = assertThrows(RadiusAuthException.class,
                () -> authenticator.authenticate(settings(primary), "alice", "alice-pass"));
        assertEquals(RadiusAuthException.Reason.UNAVAILABLE, e.getReason());
    }

    @Test
    void forgedResponseFromPrimaryFallsBackToBackup() throws Exception {
        primary.mode = FakeRadiusServer.Mode.BAD_RESPONSE_AUTHENTICATOR;
        assertEquals("127.0.0.1:" + backup.port(), authenticator.authenticate(settings(primary, backup), "alice", "alice-pass"));
    }

    @Test
    void packetWithWrongIdIsIgnored() throws Exception {
        primary.mode = FakeRadiusServer.Mode.WRONG_ID_FIRST;
        assertEquals("127.0.0.1:" + primary.port(), authenticator.authenticate(settings(primary), "alice", "alice-pass"));
    }

    @Test
    void wrongSharedSecretLooksLikeAnUnavailableServer() {
        RadiusSettings s = settings(primary);
        s.getServers().get(0).setSharedSecret("not-the-secret");
        RadiusAuthException e = assertThrows(RadiusAuthException.class, () -> authenticator.authenticate(s, "alice", "alice-pass"));
        // 服务器按 require_message_authenticator 丢弃 → 超时
        assertEquals(RadiusAuthException.Reason.UNAVAILABLE, e.getReason());
    }

    @Test
    void unresolvableHostIsUnavailableAndBackupIsUsed() throws Exception {
        RadiusSettings s = settings(backup);
        s.getServers().add(0, new RadiusSettings.Server("no-such-host.invalid", 1812, SECRET));
        assertEquals("127.0.0.1:" + backup.port(), authenticator.authenticate(s, "alice", "alice-pass"));
    }

    @Test
    void invalidInputIsRejectedWithoutSending() {
        for (String[] bad : new String[][]{{"", "x"}, {"alice", ""}, {"ali\u0000ce", "x"},
                {"alice", new String(new char[129]).replace('\0', 'a')}}) {
            RadiusAuthException e = assertThrows(RadiusAuthException.class,
                    () -> authenticator.authenticate(settings(primary), bad[0], bad[1]));
            assertEquals(RadiusAuthException.Reason.BAD_CREDENTIALS, e.getReason());
        }
        assertEquals(0, primary.requests.get());
    }

    @Test
    void testReportsEveryServerSeparately() {
        backup.mode = FakeRadiusServer.Mode.SILENT;
        List<RadiusServerResult> results = authenticator.test(settings(primary, backup), "alice", "alice-pass");
        assertEquals(2, results.size());
        assertEquals(RadiusServerResult.Outcome.ACCEPT, results.get(0).getOutcome());
        assertEquals("127.0.0.1:" + primary.port(), results.get(0).getServer());
        assertEquals(RadiusServerResult.Outcome.TIMEOUT, results.get(1).getOutcome());
        assertFalse(results.get(1).getMessage().isEmpty());

        List<RadiusServerResult> rejected = authenticator.test(settings(primary), "alice", "wrong");
        assertEquals(RadiusServerResult.Outcome.REJECT, rejected.get(0).getOutcome());
    }

    @Test
    void sharedSecretNeverAppearsInMessages() {
        primary.mode = FakeRadiusServer.Mode.BAD_RESPONSE_AUTHENTICATOR;
        List<RadiusServerResult> results = authenticator.test(settings(primary), "alice", "alice-pass");
        assertEquals(RadiusServerResult.Outcome.INVALID_RESPONSE, results.get(0).getOutcome());
        assertFalse(results.toString().contains(SECRET));
        assertFalse(results.toString().contains("alice-pass"));
    }
}
