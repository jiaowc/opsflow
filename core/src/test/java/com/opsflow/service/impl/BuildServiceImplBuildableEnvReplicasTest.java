package com.opsflow.service.impl;

import com.opsflow.api.dto.EnvDTO;
import com.opsflow.dao.mapper.EnvMapper;
import com.opsflow.dao.model.Env;
import com.opsflow.spi.ProdDeployTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.List;

import static com.opsflow.spi.ProdDeployTestSupport.env;
import static com.opsflow.spi.ProdDeployTestSupport.loginWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 可构建环境列表（GET /api/build/envs，流水线任务表单的环境下拉）带上环境的默认副本数，
 * 前端据此显示「跟随环境（N）」；没设时为 null（前端按 1 显示）。
 */
class BuildServiceImplBuildableEnvReplicasTest {

    @AfterEach
    void tearDown() {
        ProdDeployTestSupport.logout();
    }

    @Test
    void buildableEnvsCarryDefaultReplicas() {
        Env withDefault = env(10L, "test", "nonprod");
        withDefault.setDefaultReplicas(3);
        Env withoutDefault = env(11L, "dev", "nonprod");
        EnvMapper envMapper = mock(EnvMapper.class);
        when(envMapper.selectList(any())).thenReturn(Arrays.asList(withDefault, withoutDefault));

        BuildServiceImpl service = new BuildServiceImpl();
        ReflectionTestUtils.setField(service, "envMapper", envMapper);
        ReflectionTestUtils.setField(service, "prodDeployPolicy", ProdDeployTestSupport.communityPolicy());
        loginWith("pipeline:view");

        List<EnvDTO> envs = service.getBuildableEnvs();

        assertEquals(2, envs.size());
        assertEquals("test", envs.get(0).getName());
        assertEquals(Integer.valueOf(3), envs.get(0).getDefaultReplicas());
        assertNull(envs.get(1).getDefaultReplicas());
    }
}
