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

/** 可构建环境列表（GET /api/build/envs）带上拉镜像 Secret 名和实际使用的值，不能像 defaultReplicas 那样漏掉 */
class BuildServiceImplBuildableEnvPullSecretTest {

    @AfterEach
    void tearDown() {
        ProdDeployTestSupport.logout();
    }

    @Test
    void buildableEnvsCarryImagePullSecret() {
        Env configured = env(10L, "test", "nonprod");
        configured.setImagePullSecret("regcred");
        Env plain = env(11L, "dev", "nonprod");
        EnvMapper envMapper = mock(EnvMapper.class);
        when(envMapper.selectList(any())).thenReturn(Arrays.asList(configured, plain));

        BuildServiceImpl service = new BuildServiceImpl();
        ReflectionTestUtils.setField(service, "envMapper", envMapper);
        ReflectionTestUtils.setField(service, "prodDeployPolicy", ProdDeployTestSupport.communityPolicy());
        loginWith("pipeline:view");

        List<EnvDTO> envs = service.getBuildableEnvs();

        assertEquals("regcred", envs.get(0).getImagePullSecret());
        assertEquals("regcred", envs.get(0).getEffectiveImagePullSecret());
        assertNull(envs.get(1).getImagePullSecret());
        assertEquals("harbor-registry-secret", envs.get(1).getEffectiveImagePullSecret());
    }
}
