package com.opsflow.integration.ssh;

import com.opsflow.common.constant.NodeAuthTypes;
import com.opsflow.dao.model.BuildNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 连接前检查认证信息：关联凭据的节点，缺的东西要说清楚是凭据里没填，凭据本身的问题原样给出。
 */
class SshClientNodeAuthValidationTest {

    private static BuildNode node(String authType) {
        BuildNode node = new BuildNode();
        node.setHost("10.0.0.9");
        node.setAuthType(authType);
        return node;
    }

    private static NodeSshAuth auth(String type, String user, String password, String key) {
        NodeSshAuth auth = new NodeSshAuth();
        auth.setAuthType(type);
        auth.setUsername(user);
        auth.setPassword(password);
        auth.setPrivateKey(key);
        return auth;
    }

    @Test
    void credentialProblemsAreReportedAsIs() {
        assertEquals("节点关联的凭据不存在（可能已删除），请编辑节点重新选择",
                SshClient.validateNodeCredentials(node(NodeAuthTypes.CREDENTIAL),
                        NodeSshAuth.fail("节点关联的凭据不存在（可能已删除），请编辑节点重新选择")));
    }

    @Test
    void missingFieldsInCredentialSaySo() {
        BuildNode n = node(NodeAuthTypes.CREDENTIAL);
        assertEquals("节点关联的凭据里没有填 SSH 用户名",
                SshClient.validateNodeCredentials(n, auth(NodeAuthTypes.PASSWORD, null, "x", null)));
        assertEquals("节点关联的凭据里没有填 SSH 私钥",
                SshClient.validateNodeCredentials(n, auth(NodeAuthTypes.PRIVATE_KEY, "root", null, " ")));
    }

    @Test
    void inlineNodeMessagesUnchanged() {
        BuildNode n = node(NodeAuthTypes.PASSWORD);
        assertEquals("节点未配置 SSH 密码",
                SshClient.validateNodeCredentials(n, auth(NodeAuthTypes.PASSWORD, "root", null, null)));
        assertNull(SshClient.validateNodeCredentials(n, auth(NodeAuthTypes.PASSWORD, "root", "x", null)));
        BuildNode noHost = node(NodeAuthTypes.PASSWORD);
        noHost.setHost(" ");
        assertEquals("节点未配置 SSH 主机地址",
                SshClient.validateNodeCredentials(noHost, auth(NodeAuthTypes.PASSWORD, "root", "x", null)));
    }
}
