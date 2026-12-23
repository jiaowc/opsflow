package com.opsflow.web.controller;

import com.opsflow.api.dto.SystemConfigDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.SystemConfigMapper;
import com.opsflow.dao.model.SystemConfig;
import com.opsflow.service.SystemConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** RADIUS 配置同 LDAP：只能走专用接口（加密共享密钥），通用接口不能写，列表里共享密钥打码 */
class SystemConfigControllerRadiusGuardTest {

    private SystemConfigController controller;
    private SystemConfigService configService;
    private SystemConfigMapper mapper;

    @BeforeEach
    void setUp() {
        controller = new SystemConfigController();
        configService = mock(SystemConfigService.class);
        mapper = mock(SystemConfigMapper.class);
        ReflectionTestUtils.setField(controller, "systemConfigService", configService);
        ReflectionTestUtils.setField(controller, "systemConfigMapper", mapper);
    }

    private static SystemConfig row(String type, String key, String value) {
        SystemConfig c = new SystemConfig();
        c.setConfigType(type);
        c.setConfigKey(key);
        c.setConfigValue(value);
        return c;
    }

    @Test
    void genericWritesOfRadiusTypeAreRejected() {
        SystemConfigDTO dto = new SystemConfigDTO();
        dto.setConfigType(" RADIUS ");
        dto.setConfigKey("skipPlatformTwoFactor");
        dto.setConfigValue("true");
        assertThrows(BusinessException.class, () -> controller.saveConfig(dto));

        Map<String, Object> batch = new HashMap<>();
        batch.put("configType", "radius");
        batch.put("values", Map.of("server.0.sharedSecret", "plain"));
        assertThrows(BusinessException.class, () -> controller.saveBatch(batch));

        verify(configService, never()).save(anyString(), anyString(), anyString(), any());
        verify(configService, never()).saveBatch(anyString(), any());
    }

    @Test
    void listMasksRadiusSharedSecrets() {
        List<SystemConfig> rows = Arrays.asList(
                row("radius", "server.0.sharedSecret", "enc:v1:abc"),
                row("radius", "server.0.host", "r1.example.com"),
                row("radius", "server.1.sharedSecret", ""));
        when(mapper.selectList(any())).thenReturn(rows);

        List<SystemConfigDTO> list = controller.getConfigsByType("radius");
        assertEquals("******", list.get(0).getConfigValue());
        assertEquals("r1.example.com", list.get(1).getConfigValue());
        assertEquals("", list.get(2).getConfigValue());
    }
}
