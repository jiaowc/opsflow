package com.opsflow.web.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.opsflow.api.dto.BuildNodeDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.BuildNodeMapper;
import com.opsflow.dao.mapper.CredentialMapper;
import com.opsflow.dao.model.BuildNode;
import com.opsflow.dao.model.Credential;
import com.opsflow.integration.credential.ComponentAuthResolver;
import com.opsflow.integration.ssh.NodeSshAuthResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 节点关联凭据：新建、编辑时检查凭据，用户名取凭据里的，节点上不再留密码和私钥；
 * 改回密码 / 私钥时清掉凭据关联，并且要重新填密码或私钥。
 */
class NodeControllerCredentialTest {

    private NodeController controller;
    private BuildNodeMapper buildNodeMapper;
    private CredentialMapper credentialMapper;

    @BeforeEach
    void setUp() {
        controller = new NodeController();
        buildNodeMapper = mock(BuildNodeMapper.class);
        credentialMapper = mock(CredentialMapper.class);
        NodeSshAuthResolver resolver = new NodeSshAuthResolver();
        ReflectionTestUtils.setField(resolver, "credentialMapper", credentialMapper);
        ReflectionTestUtils.setField(resolver, "componentAuthResolver", new ComponentAuthResolver());
        ReflectionTestUtils.setField(controller, "buildNodeMapper", buildNodeMapper);
        ReflectionTestUtils.setField(controller, "credentialMapper", credentialMapper);
        ReflectionTestUtils.setField(controller, "authResolver", resolver);

        Credential ssh = new Credential();
        ssh.setId(7L);
        ssh.setName("prod-ssh");
        ssh.setCredentialType("ssh_key");
        ssh.setStatus(1);
        ssh.setConfigData("{\"username\":\"deploy\",\"privateKey\":\"KEY\"}");
        when(credentialMapper.selectById(7L)).thenReturn(ssh);
        Credential disabled = new Credential();
        disabled.setId(8L);
        disabled.setName("old-ssh");
        disabled.setCredentialType("ssh_password");
        disabled.setStatus(0);
        when(credentialMapper.selectById(8L)).thenReturn(disabled);
    }

    private static BuildNodeDTO createRequest(String authType) {
        BuildNodeDTO req = new BuildNodeDTO();
        req.setName("build-1");
        req.setNodeType("build");
        req.setHost("10.0.0.9");
        req.setAuthType(authType);
        return req;
    }

    @Test
    void createWithCredentialTakesUsernameFromCredentialAndKeepsNoSecrets() {
        BuildNodeDTO req = createRequest(NodeController.AUTH_CREDENTIAL);
        req.setCredentialId(7L);
        req.setPassword("ignored");

        BuildNodeDTO dto = controller.createNode(req);

        ArgumentCaptor<BuildNode> saved = ArgumentCaptor.forClass(BuildNode.class);
        verify(buildNodeMapper).insert(saved.capture());
        assertEquals(7L, saved.getValue().getCredentialId());
        assertEquals("deploy", saved.getValue().getUsername());
        assertNull(saved.getValue().getPassword());
        assertNull(saved.getValue().getPrivateKey());
        assertEquals("prod-ssh", dto.getCredentialName());
        assertEquals("deploy", dto.getUsername());
        assertFalse(dto.getHasPassword());
    }

    @Test
    void createWithoutUsableCredentialIsRejected() {
        BuildNodeDTO none = createRequest(NodeController.AUTH_CREDENTIAL);
        assertThrows(BusinessException.class, () -> controller.createNode(none));
        BuildNodeDTO disabled = createRequest(NodeController.AUTH_CREDENTIAL);
        disabled.setCredentialId(8L);
        assertThrows(BusinessException.class, () -> controller.createNode(disabled));
        verify(buildNodeMapper, never()).insert(any(BuildNode.class));
    }

    @Test
    void createWithPasswordStillNeedsUsernameAndIgnoresCredentialId() {
        BuildNodeDTO noUser = createRequest(NodeController.AUTH_PASSWORD);
        noUser.setPassword("x");
        assertThrows(BusinessException.class, () -> controller.createNode(noUser));

        BuildNodeDTO req = createRequest(NodeController.AUTH_PASSWORD);
        req.setUsername("root");
        req.setPassword("x");
        req.setCredentialId(7L);
        controller.createNode(req);
        ArgumentCaptor<BuildNode> saved = ArgumentCaptor.forClass(BuildNode.class);
        verify(buildNodeMapper).insert(saved.capture());
        assertNull(saved.getValue().getCredentialId());
        assertEquals("root", saved.getValue().getUsername());
    }

    private BuildNode existingPasswordNode() {
        BuildNode node = new BuildNode();
        node.setId(3L);
        node.setName("build-1");
        node.setNodeType("build");
        node.setHost("10.0.0.9");
        node.setAuthType(NodeController.AUTH_PASSWORD);
        node.setUsername("root");
        node.setPassword("old");
        when(buildNodeMapper.selectById(3L)).thenReturn(node);
        return node;
    }

    @SuppressWarnings("unchecked")
    private String clearedColumns() {
        ArgumentCaptor<Wrapper<BuildNode>> wrapper = ArgumentCaptor.forClass(Wrapper.class);
        verify(buildNodeMapper).update(isNull(), wrapper.capture());
        return ((UpdateWrapper<BuildNode>) wrapper.getValue()).getSqlSet();
    }

    @Test
    void switchingToCredentialClearsStoredSecrets() {
        existingPasswordNode();
        BuildNodeDTO req = new BuildNodeDTO();
        req.setAuthType(NodeController.AUTH_CREDENTIAL);
        req.setCredentialId(7L);

        BuildNodeDTO dto = controller.updateNode(3L, req);

        assertEquals(7L, dto.getCredentialId());
        assertEquals("deploy", dto.getUsername());
        String sets = clearedColumns();
        assertTrue(sets.contains("password") && sets.contains("private_key") && sets.contains("private_key_passphrase"), sets);
    }

    @Test
    void editingCredentialNodeWithoutCredentialIdKeepsItAndSwitchingBackNeedsPassword() {
        BuildNode node = existingPasswordNode();
        node.setAuthType(NodeController.AUTH_CREDENTIAL);
        node.setCredentialId(7L);
        node.setPassword(null);

        BuildNodeDTO keep = new BuildNodeDTO();
        keep.setDescription("改个描述");
        assertEquals(7L, controller.updateNode(3L, keep).getCredentialId());
        verify(buildNodeMapper, never()).update(isNull(), any());

        BuildNodeDTO back = new BuildNodeDTO();
        back.setAuthType(NodeController.AUTH_PASSWORD);
        back.setUsername("root");
        assertThrows(BusinessException.class, () -> controller.updateNode(3L, back), "改回密码要重新填密码");
    }

    @Test
    void switchingBackToPasswordClearsCredentialLink() {
        BuildNode node = existingPasswordNode();
        node.setAuthType(NodeController.AUTH_CREDENTIAL);
        node.setCredentialId(7L);
        node.setPassword(null);

        BuildNodeDTO back = new BuildNodeDTO();
        back.setAuthType(NodeController.AUTH_PASSWORD);
        back.setUsername("root");
        back.setPassword("new");
        BuildNodeDTO dto = controller.updateNode(3L, back);

        assertNull(dto.getCredentialId());
        assertTrue(clearedColumns().contains("credential_id"));
    }
}
