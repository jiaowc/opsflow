package com.opsflow.service.impl.pipeline;

import com.opsflow.dao.model.BuildJob;
import com.opsflow.dao.model.Env;
import com.opsflow.dao.model.Service;
import com.opsflow.integration.pipeline.PipelineExecutionContext;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 执行上下文带上服务的「构建产物」，构建步骤收集产物时按它选 jar */
class PipelineJobRunnerArtifactPathTest {

    private PipelineExecutionContext contextFor(String artifactPath) {
        PipelineJobRunner runner = MockInjector.inject(new PipelineJobRunner());
        BuildJob job = new BuildJob();
        job.setId(1L);
        job.setBranch("master");
        Service service = new Service();
        service.setId(2L);
        service.setCode("ruoyi-auth");
        service.setArtifactPath(artifactPath);
        Env env = new Env();
        env.setId(3L);
        env.setName("test");
        return ReflectionTestUtils.invokeMethod(runner, "buildContext", job, service, env, null);
    }

    @Test
    void serviceInfoCarriesTheArtifactPath() {
        assertEquals("ruoyi-auth", contextFor("ruoyi-auth").getService().getArtifactPath());
        assertNull(contextFor(null).getService().getArtifactPath());
    }
}
