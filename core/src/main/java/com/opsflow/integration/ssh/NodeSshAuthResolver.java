package com.opsflow.integration.ssh;

import com.opsflow.common.constant.NodeAuthTypes;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.CredentialMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Credential;
import com.opsflow.integration.credential.ComponentAuthResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.Map;

/**
 * 解析节点的 SSH 认证信息：认证方式为「关联凭据」时从凭据取用户名、密码或私钥，否则用节点自己保存的。
 */
@Component
public class NodeSshAuthResolver {

    @Autowired
    private CredentialMapper credentialMapper;

    @Autowired
    private ComponentAuthResolver componentAuthResolver;

    public NodeSshAuth resolve(BuildNode node) {
        if (node != null && NodeAuthTypes.CREDENTIAL.equals(node.getAuthType())) {
            return fromCredential(node);
        }
        return fromNode(node);
    }

    /** 节点自己保存的认证信息（不查库） */
    public static NodeSshAuth fromNode(BuildNode node) {
        NodeSshAuth auth = new NodeSshAuth();
        if (node == null) {
            return NodeSshAuth.fail("节点不存在");
        }
        String authType = node.getAuthType() != null ? node.getAuthType() : NodeAuthTypes.PASSWORD;
        auth.setAuthType(authType);
        auth.setUsername(node.getUsername());
        auth.setPassword(node.getPassword());
        auth.setPrivateKey(node.getPrivateKey());
        auth.setPassphrase(node.getPrivateKeyPassphrase());
        return auth;
    }

    private NodeSshAuth fromCredential(BuildNode node) {
        if (node.getCredentialId() == null) {
            return NodeSshAuth.fail("节点认证方式是「关联凭据」，但没有选择凭据，请编辑节点重新选择");
        }
        Credential credential = credentialMapper.selectById(node.getCredentialId());
        if (credential == null) {
            return NodeSshAuth.fail("节点关联的凭据不存在（可能已删除），请编辑节点重新选择");
        }
        if (credential.getStatus() == null || credential.getStatus() != 1) {
            return NodeSshAuth.fail("节点关联的凭据「" + credential.getName() + "」已禁用，请启用凭据或编辑节点改选其他凭据");
        }
        if (!NodeAuthTypes.isSshCredentialType(credential.getCredentialType())) {
            return NodeSshAuth.fail("节点关联的凭据「" + credential.getName()
                    + "」不是 SSH 类型（SSH 账户密码 / SSH 公钥/私钥），请编辑节点改选其他凭据");
        }
        Map<String, String> config = configOf(credential);
        NodeSshAuth auth = new NodeSshAuth();
        auth.setUsername(trimToNull(config.get("username")));
        if (NodeAuthTypes.CREDENTIAL_SSH_KEY.equals(credential.getCredentialType())) {
            auth.setAuthType(NodeAuthTypes.PRIVATE_KEY);
            auth.setPrivateKey(config.get("privateKey"));
            auth.setPassphrase(config.get("passphrase"));
        } else {
            auth.setAuthType(NodeAuthTypes.PASSWORD);
            auth.setPassword(config.get("password"));
        }
        return auth;
    }

    /**
     * 保存节点时检查要关联的凭据：存在、已启用、是 SSH 类型。
     *
     * @return 凭据（调用方用它的用户名做展示）
     */
    public Credential requireUsableCredential(Long credentialId) {
        if (credentialId == null) {
            throw new BusinessException("请选择凭据");
        }
        Credential credential = credentialMapper.selectById(credentialId);
        if (credential == null) {
            throw new BusinessException("凭据不存在，请刷新后重新选择");
        }
        if (credential.getStatus() == null || credential.getStatus() != 1) {
            throw new BusinessException("凭据「" + credential.getName() + "」已禁用，请先启用或改选其他凭据");
        }
        if (!NodeAuthTypes.isSshCredentialType(credential.getCredentialType())) {
            throw new BusinessException("节点只能关联 SSH 类型的凭据（SSH 账户密码 / SSH 公钥/私钥）");
        }
        return credential;
    }

    /** 凭据里的 SSH 用户名（凭据缺失或没填时返回 null） */
    public String usernameOf(Credential credential) {
        return credential == null ? null : trimToNull(configOf(credential).get("username"));
    }

    private Map<String, String> configOf(Credential credential) {
        Map<String, String> config = componentAuthResolver.fromCredential(credential).getAuthConfig();
        return config != null ? config : Collections.emptyMap();
    }

    private static String trimToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }
}
