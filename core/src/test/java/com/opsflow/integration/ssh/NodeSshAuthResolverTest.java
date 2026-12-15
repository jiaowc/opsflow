package com.opsflow.integration.ssh;

import com.opsflow.common.constant.NodeAuthTypes;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.CredentialMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Credential;
import com.opsflow.integration.credential.ComponentAuthResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 节点认证方式为「关联凭据」时，SSH 用户名、密码或私钥从凭据取；凭据删了、禁用了、类型不对时给出能看懂的原因。
 */
class NodeSshAuthResolverTest {

    private NodeSshAuthResolver resolver;
    private CredentialMapper credentialMapper;

    @BeforeEach
    void setUp() {
        resolver = new NodeSshAuthResolver();
        credentialMapper = mock(CredentialMapper.class);
        ReflectionTestUtils.setField(resolver, "credentialMapper", credentialMapper);
        ReflectionTestUtils.setField(resolver, "componentAuthResolver", new ComponentAuthResolver());
    }

    private static Credential credential(long id, String type, int status, String configJson) {
        Credential c = new Credential();
        c.setId(id);
        c.setName("cred-" + id);
        c.setCredentialType(type);
        c.setStatus(status);
        c.setConfigData(configJson);
        return c;
    }

    private static BuildNode credentialNode(Long credentialId) {
        BuildNode node = new BuildNode();
        node.setId(9L);
        node.setHost("10.0.0.9");
        node.setAuthType(NodeAuthTypes.CREDENTIAL);
        node.setCredentialId(credentialId);
        node.setUsername("stale-user");
        return node;
    }

    @Test
    void sshPasswordCredentialGivesPasswordLogin() {
        when(credentialMapper.selectById(1L)).thenReturn(
                credential(1, "ssh_password", 1, "{\"username\":\" deploy \",\"password\":\"p@ss\"}"));

        NodeSshAuth auth = resolver.resolve(credentialNode(1L));

        assertNull(auth.getError());
        assertEquals(NodeAuthTypes.PASSWORD, auth.getAuthType());
        assertEquals("deploy", auth.getUsername(), "用户名以凭据为准，不用节点上记的");
        assertEquals("p@ss", auth.getPassword());
    }

    @Test
    void sshKeyCredentialGivesKeyLogin() {
        when(credentialMapper.selectById(2L)).thenReturn(credential(2, "ssh_key", 1,
                "{\"username\":\"root\",\"privateKey\":\"-----BEGIN KEY-----\",\"passphrase\":\"pp\"}"));

        NodeSshAuth auth = resolver.resolve(credentialNode(2L));

        assertNull(auth.getError());
        assertEquals(NodeAuthTypes.PRIVATE_KEY, auth.getAuthType());
        assertEquals("root", auth.getUsername());
        assertEquals("-----BEGIN KEY-----", auth.getPrivateKey());
        assertEquals("pp", auth.getPassphrase());
    }

    @Test
    void unusableCredentialExplainsWhy() {
        when(credentialMapper.selectById(3L)).thenReturn(credential(3, "ssh_password", 0, "{}"));
        when(credentialMapper.selectById(4L)).thenReturn(credential(4, "kubeconfig", 1, "{}"));

        assertTrue(resolver.resolve(credentialNode(null)).getError().contains("没有选择凭据"));
        assertTrue(resolver.resolve(credentialNode(99L)).getError().contains("不存在"));
        assertTrue(resolver.resolve(credentialNode(3L)).getError().contains("已禁用"));
        assertTrue(resolver.resolve(credentialNode(4L)).getError().contains("不是 SSH 类型"));
    }

    @Test
    void inlineNodeAuthIsUnchanged() {
        BuildNode node = new BuildNode();
        node.setAuthType(NodeAuthTypes.PRIVATE_KEY);
        node.setUsername("ops");
        node.setPrivateKey("KEY");
        node.setPrivateKeyPassphrase("pp");

        NodeSshAuth auth = resolver.resolve(node);

        assertEquals(NodeAuthTypes.PRIVATE_KEY, auth.getAuthType());
        assertEquals("ops", auth.getUsername());
        assertEquals("KEY", auth.getPrivateKey());
        assertEquals("pp", auth.getPassphrase());
    }

    @Test
    void savingRequiresEnabledSshCredential() {
        when(credentialMapper.selectById(3L)).thenReturn(credential(3, "ssh_password", 0, "{}"));
        when(credentialMapper.selectById(4L)).thenReturn(credential(4, "token", 1, "{}"));
        when(credentialMapper.selectById(5L)).thenReturn(credential(5, "ssh_key", 1, "{}"));

        assertThrows(BusinessException.class, () -> resolver.requireUsableCredential(null));
        assertThrows(BusinessException.class, () -> resolver.requireUsableCredential(99L));
        assertThrows(BusinessException.class, () -> resolver.requireUsableCredential(3L));
        assertThrows(BusinessException.class, () -> resolver.requireUsableCredential(4L));
        assertEquals(5L, resolver.requireUsableCredential(5L).getId());
    }
}
