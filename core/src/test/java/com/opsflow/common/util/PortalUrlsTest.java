package com.opsflow.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 访问地址 → 根地址、站内链接 */
class PortalUrlsTest {

    @Test
    void 去掉末尾斜杠_查询串和锚点() {
        assertEquals("https://ops.example.com", PortalUrls.root(" https://ops.example.com// "));
        assertEquals("http://ops:8080", PortalUrls.root("http://ops:8080/?a=1#x"));
        assertNull(PortalUrls.root(" "));
        assertNull(PortalUrls.root(null));
    }

    @Test
    void 去掉旧示例里的页面路径() {
        assertEquals("http://opsflow.internal:8080", PortalUrls.root("http://opsflow.internal:8080/tasks"));
        assertEquals("http://opsflow.internal:8080", PortalUrls.root("http://opsflow.internal:8080/tasks/"));
        assertEquals("http://ops", PortalUrls.root("http://ops/pipeline?job=3"));
        assertEquals("http://ops", PortalUrls.root("http://ops/pipeline-config#notify-settings"));
    }

    @Test
    void 保留反向代理的子路径() {
        assertEquals("https://example.com/opsflow", PortalUrls.root("https://example.com/opsflow/"));
        assertEquals("https://example.com/opsflow", PortalUrls.root("https://example.com/opsflow/tasks"));
        assertEquals("https://example.com/my-tasks", PortalUrls.root("https://example.com/my-tasks"));
    }

    @Test
    void 主机名和页面同名时不误删() {
        assertEquals("http://tasks", PortalUrls.root("http://tasks"));
        assertEquals("http://tasks", PortalUrls.root("http://tasks/tasks"));
    }

    @Test
    void 拼站内链接() {
        assertEquals("http://ops/x/tasks?id=7", PortalUrls.link("http://ops/x/tasks", "/tasks?id=7"));
        assertNull(PortalUrls.link("", "/tasks?id=7"));
    }

    @Test
    void 只认完整的http地址() {
        assertTrue(PortalUrls.isHttpUrl("https://ops.example.com/x"));
        assertTrue(PortalUrls.isHttpUrl(" http://10.0.0.1:8080 "));
        for (String bad : new String[]{"ops.example.com", "ftp://ops", "javascript:alert(1)", "http://", "http://a b"}) {
            assertFalse(PortalUrls.isHttpUrl(bad), bad);
        }
    }
}
