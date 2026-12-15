package com.opsflow.web.controller;

import com.opsflow.api.dto.SystemConfigDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.SystemConfigMapper;
import com.opsflow.service.SystemConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** 审计保留天数要校验范围、记审计新旧值，只能走专用接口，通用配置接口不能写 */
class SystemConfigControllerRetentionGuardTest {

    @Test
    void 通用配置接口不能写保留设置() {
        SystemConfigController controller = new SystemConfigController();
        SystemConfigService configService = mock(SystemConfigService.class);
        ReflectionTestUtils.setField(controller, "systemConfigService", configService);
        ReflectionTestUtils.setField(controller, "systemConfigMapper", mock(SystemConfigMapper.class));

        SystemConfigDTO dto = new SystemConfigDTO();
        dto.setConfigType(" Retention ");
        dto.setConfigKey("auditDays");
        dto.setConfigValue("1");
        BusinessException single = assertThrows(BusinessException.class, () -> controller.saveConfig(dto));
        assertEquals("审计保留天数请在「操作审计」页面或用 /api/system/retention/audit 接口修改", single.getMessage());

        Map<String, Object> batch = new HashMap<>();
        batch.put("configType", "RETENTION");
        batch.put("values", Map.of("auditDays", "1"));
        assertThrows(BusinessException.class, () -> controller.saveBatch(batch));

        verify(configService, never()).save(any(), any(), any(), any());
        verify(configService, never()).saveBatch(any(), any());
    }
}
