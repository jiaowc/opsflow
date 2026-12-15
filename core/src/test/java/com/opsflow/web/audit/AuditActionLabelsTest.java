package com.opsflow.web.audit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 扩展接口的审计动作名 */
class AuditActionLabelsTest {

    @Test
    void 核对组织成员接口有审计动作名() {
        assertTrue(AuditActionResolver.actionLabels().contains("核对组织成员"));
    }

    @Test
    void 查看上线任务配置原文进审计且有动作名() {
        String path = "/api/task/12/config-changes/3/reveal";
        assertTrue(AuditActionResolver.shouldAudit("POST", path));
        assertEquals("查看配置原文", AuditActionResolver.actionName("POST", path));
        assertEquals("上线任务", AuditActionResolver.moduleName(path));
    }

    @Test
    void 回滚上线任务配置进审计且有动作名() {
        String one = "/api/task/12/config-changes/3/rollback";
        String all = "/api/task/12/config-changes/rollback";
        assertTrue(AuditActionResolver.shouldAudit("POST", one));
        assertTrue(AuditActionResolver.shouldAudit("POST", all));
        assertEquals("回滚配置项", AuditActionResolver.actionName("POST", one));
        assertEquals("回滚全部配置", AuditActionResolver.actionName("POST", all));
    }

    @Test
    void OIDC身份源和登录方式的审计动作名() {
        assertEquals("新建 OIDC 身份源", AuditActionResolver.actionName("POST", "/api/system/login-providers"));
        assertEquals("修改", AuditActionResolver.actionName("PUT", "/api/system/login-providers/1"));
        assertEquals("删除", AuditActionResolver.actionName("DELETE", "/api/system/login-providers/1"));
        assertEquals("测试 OIDC 连接", AuditActionResolver.actionName("POST", "/api/system/login-providers/test"));
        assertEquals("绑定登录方式", AuditActionResolver.actionName("POST", "/api/auth/identities/oidc%3Akc/bind"));
        assertEquals("解绑登录方式", AuditActionResolver.actionName("DELETE", "/api/auth/identities/oidc%3Akc"));
    }

    /** 请求体里有应用密钥，只记动作不记内容 */
    @Test
    void 办公平台通知设置的审计动作名_不记请求体() {
        String path = "/api/notify/office-settings";
        assertEquals("通知设置", AuditActionResolver.moduleName(path));
        assertEquals("保存办公平台通知", AuditActionResolver.actionName("PUT", path));
        assertEquals("测试办公平台连接", AuditActionResolver.actionName("POST", path + "/test"));
        assertEquals("发送办公平台测试消息", AuditActionResolver.actionName("POST", path + "/test-message"));
        assertTrue(AuditActionResolver.hideBody(path) && AuditActionResolver.hideBody(path + "/test"));
    }

    /** 免登录的地址，谁都能调，记审计会被刷满 */
    @Test
    void 办公平台的回调不记审计() {
        assertTrue(!AuditActionResolver.shouldAudit("POST", "/api/notify/wechatwork/callback"));
        assertTrue(AuditActionResolver.shouldAudit("PUT", "/api/notify/office-settings"));
    }
}
