package com.opsflow.web.controller;

import com.opsflow.api.dto.PipelineDTO;
import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PipelineMapper;
import com.opsflow.dao.model.Pipeline;
import com.opsflow.support.MockInjector;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 流水线模版里步骤覆盖的正文（dockerfileContent / deploymentTemplateContent / serviceTemplateContent）
 * 和文件模版一样做结构检查，写错了保存时拒绝，原因里带上是第几个步骤。
 */
class PipelineControllerTemplateContentTest {

    private static PipelineStepDTO step(Long templateId, String name, String key, String content) {
        PipelineStepDTO s = new PipelineStepDTO();
        s.setStepTemplateId(templateId);
        s.setStepName(name);
        if (key != null) {
            Map<String, String> params = new HashMap<>();
            params.put(key, content);
            s.setParameters(params);
        }
        return s;
    }

    private static PipelineDTO pipeline(PipelineStepDTO... steps) {
        PipelineDTO dto = new PipelineDTO();
        dto.setName("cicd");
        dto.setPipelineType("cicd");
        dto.setSteps(Arrays.asList(steps));
        return dto;
    }

    @Test
    void createRejectsBadOverriddenContentWithStepPosition() {
        PipelineController controller = MockInjector.inject(new PipelineController());
        PipelineMapper mapper = MockInjector.field(controller, "pipelineMapper");

        PipelineDTO bad = pipeline(
                step(3L, "后端镜像制作", "dockerfileContent", "FROM eclipse-temurin:8-jre\n"),
                step(9L, "渲染模版", "deploymentTemplateContent", "apiVersion: apps/v1\nkind: StatefulSet\nmetadata:\n  name: a\n"));
        String message = assertThrows(BusinessException.class, () -> controller.createPipeline(bad)).getMessage();
        assertTrue(message.startsWith("第 2 个步骤「渲染模版」的 Deployment 模版内容有误：第 2 行"), message);
        verify(mapper, never()).insert(any(Pipeline.class));

        PipelineDTO badDockerfile = pipeline(step(3L, null, "dockerfileContent", "RUN echo hi\n"));
        message = assertThrows(BusinessException.class, () -> controller.createPipeline(badDockerfile)).getMessage();
        assertTrue(message.startsWith("第 1 个步骤的 Dockerfile 模版内容有误：第 1 行"), message);
    }

    @Test
    void updateRejectsBadOverriddenServiceContent() {
        PipelineController controller = MockInjector.inject(new PipelineController());
        PipelineMapper mapper = MockInjector.field(controller, "pipelineMapper");
        Pipeline stored = new Pipeline();
        stored.setId(4L);
        stored.setName("cicd");
        stored.setPipelineType("cicd");
        when(mapper.selectById(4L)).thenReturn(stored);

        PipelineDTO bad = pipeline(step(9L, "渲染模版", "serviceTemplateContent", "apiVersion: v1\nkind: Service\nmetadata:\n\tname: a\n"));
        String message = assertThrows(BusinessException.class, () -> controller.updatePipeline(4L, bad)).getMessage();
        assertTrue(message.startsWith("第 1 个步骤「渲染模版」的 Service 模版内容有误：第 4 行"), message);
        verify(mapper, never()).updateById(any(Pipeline.class));
    }

    @Test
    void stepsWithoutOverriddenContentOrWithGoodContentAreSaved() {
        PipelineController controller = MockInjector.inject(new PipelineController());
        PipelineMapper mapper = MockInjector.field(controller, "pipelineMapper");

        controller.createPipeline(pipeline(
                step(1L, "拉取代码", null, null),
                step(3L, "后端镜像制作", "dockerfileContent", "ARG V=8\nFROM eclipse-temurin:${V}-jre\n"),
                step(9L, "渲染模版", "deploymentTemplateContent", "  ")));
        verify(mapper).insert(any(Pipeline.class));
    }
}
