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

/** 执行上下文带上环境的「镜像命名空间」 */
class PipelineJobRunnerImageNamespaceTest {

    private PipelineExecutionContext contextFor(String imageNamespace) {
        PipelineJobRunner runner = MockInjector.inject(new PipelineJobRunner());
        BuildJob job = new BuildJob();
        job.setId(1L);
        job.setBranch("master");
        Service service = new Service();
        service.setId(2L);
        service.setCode("ruoyi-auth");
        Env env = new Env();
        env.setId(3L);
        env.setName("test");
        env.setK8sNamespace("ruoyi-test");
        env.setImageNamespace(imageNamespace);
        return ReflectionTestUtils.invokeMethod(runner, "buildContext", job, service, env, null);
    }

    @Test
    void environmentInfoCarriesTheImageNamespace() {
        assertEquals("ruoyi", contextFor("ruoyi").getEnvironment().getImageNamespace());
        assertNull(contextFor(null).getEnvironment().getImageNamespace());
    }
}
