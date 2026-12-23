package com.opsflow.service.impl;

import com.opsflow.api.dto.PipelineStepDTO;
import com.opsflow.api.dto.PipelineTemplateDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import com.opsflow.dao.model.PipelineStepDef;
import com.opsflow.service.PipelineTemplateService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;

/**
 * 流水线引用的步骤定义被删除后，解析步骤要报错让任务失败，不能悄悄少一步。
 */
@ExtendWith(MockitoExtension.class)
class PipelineStepResolveServiceImplTest {

    @Mock
    private PipelineStepDefMapper pipelineStepDefMapper;

    @Mock
    private PipelineTemplateService pipelineTemplateService;

    @InjectMocks
    private PipelineStepResolveServiceImpl service;

    @Test
    void missingStepDefFailsInsteadOfBeingSkipped() {
        lenient().when(pipelineStepDefMapper.selectById(7L)).thenReturn(def(7L, "拉代码", "checkout"));
        lenient().when(pipelineStepDefMapper.selectById(8L)).thenReturn(null);

        BusinessException e = assertThrows(BusinessException.class,
                () -> service.resolveSteps(Arrays.asList(ref(1, 7L), ref(2, 8L))));

        assertTrue(e.getMessage().contains("第 2 步"), e.getMessage());
        assertTrue(e.getMessage().contains("ID 8"), e.getMessage());
        assertTrue(e.getMessage().contains("已被删除"), e.getMessage());
    }

    @Test
    void existingStepDefsStillResolveInOrder() {
        lenient().when(pipelineStepDefMapper.selectById(7L)).thenReturn(def(7L, "拉代码", "checkout"));
        lenient().when(pipelineStepDefMapper.selectById(9L)).thenReturn(def(9L, "构建", "build"));

        List<PipelineStepDTO> steps = service.resolveSteps(Arrays.asList(ref(2, 9L), ref(1, 7L)));

        assertEquals(2, steps.size());
        assertEquals("拉代码", steps.get(0).getStepName());
        assertEquals("构建", steps.get(1).getStepName());
    }

    @Test
    void deletedDockerfileTemplateFailsInsteadOfUsingTheCachedCopy() {
        PipelineStepDef image = def(3L, "镜像制作", "docker_build");
        // 步骤定义里缓存着保存时的模版正文：模版删掉后以前会悄悄继续用这份旧正文
        image.setContentConfig("{\"dockerfileTemplateId\":\"21\",\"dockerfileContent\":\"FROM old\"}");
        lenient().when(pipelineStepDefMapper.selectById(3L)).thenReturn(image);
        lenient().when(pipelineTemplateService.getById(21L)).thenReturn(null);

        BusinessException e = assertThrows(BusinessException.class,
                () -> service.resolveSteps(Arrays.asList(ref(1, 3L))));

        assertTrue(e.getMessage().contains("Dockerfile 模版（ID 21）已被删除"), e.getMessage());
        assertTrue(e.getMessage().contains("镜像制作"), e.getMessage());
    }

    @Test
    void deletedServiceTemplateOverriddenByPipelineFailsToo() {
        PipelineStepDef render = def(9L, "渲染模版", "render_template");
        render.setContentConfig("{\"deploymentTemplateId\":\"2\",\"deploymentTemplateContent\":\"kind: Deployment\"}");
        lenient().when(pipelineStepDefMapper.selectById(9L)).thenReturn(render);
        PipelineTemplateDTO deployment = new PipelineTemplateDTO();
        deployment.setContent("kind: Deployment");
        lenient().when(pipelineTemplateService.getById(2L)).thenReturn(deployment);
        lenient().when(pipelineTemplateService.getById(30L)).thenReturn(null);
        PipelineStepDTO step = ref(1, 9L);
        // 流水线参数里改选了一个 Service 模版，它已被删除：以前不生成 Service 也不提示
        step.setParameters(java.util.Collections.singletonMap("serviceTemplateId", "30"));

        BusinessException e = assertThrows(BusinessException.class,
                () -> service.resolveSteps(Arrays.asList(step)));

        assertTrue(e.getMessage().contains("Service 模版（ID 30）已被删除"), e.getMessage());
    }

    @Test
    void deletedTemplateIsIgnoredWhenThePipelineOverridesTheContent() {
        PipelineStepDef image = def(3L, "镜像制作", "docker_build");
        image.setContentConfig("{\"dockerfileTemplateId\":\"21\"}");
        lenient().when(pipelineStepDefMapper.selectById(3L)).thenReturn(image);
        lenient().when(pipelineTemplateService.getById(21L)).thenReturn(null);
        PipelineStepDTO step = ref(1, 3L);
        // 流水线显式写了正文，模版本来就不会被使用
        step.setParameters(java.util.Collections.singletonMap("dockerfileContent", "FROM mine"));

        List<PipelineStepDTO> steps = service.resolveSteps(Arrays.asList(step));

        assertEquals("FROM mine", steps.get(0).getParameters().get("dockerfileContent"));
    }

    // ---- 超时：流水线覆盖 → 步骤定义 → 配置的默认值（默认 3600 秒，以前是 60 秒） ----

    @Test
    void stepDefWithoutTimeoutUsesTheDefaultOfOneHour() {
        lenient().when(pipelineStepDefMapper.selectById(9L)).thenReturn(def(9L, "构建", "build"));
        List<PipelineStepDTO> steps = service.resolveSteps(Arrays.asList(ref(1, 9L)));
        assertEquals(3600, steps.get(0).getTimeoutSeconds());
    }

    @Test
    void stepDefWithoutTimeoutUsesTheConfiguredDefault() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "stepDefaultTimeout",
                new com.opsflow.integration.pipeline.StepDefaultTimeout(1800));
        lenient().when(pipelineStepDefMapper.selectById(9L)).thenReturn(def(9L, "构建", "build"));
        assertEquals(1800, service.resolveSteps(Arrays.asList(ref(1, 9L))).get(0).getTimeoutSeconds());
    }

    @Test
    void filledTimeoutsAreKept() {
        PipelineStepDef build = def(9L, "构建", "build");
        build.setTimeoutSeconds(60);
        lenient().when(pipelineStepDefMapper.selectById(9L)).thenReturn(build);
        // 步骤定义填了 60：照旧 60
        assertEquals(60, service.resolveSteps(Arrays.asList(ref(1, 9L))).get(0).getTimeoutSeconds());
        // 流水线里覆盖了超时：以覆盖为准
        PipelineStepDTO override = ref(1, 9L);
        override.setTimeoutSeconds(900);
        assertEquals(900, service.resolveSteps(Arrays.asList(override)).get(0).getTimeoutSeconds());
    }

    @Test
    void inlineStepWithoutTimeoutUsesTheDefault() {
        PipelineStepDTO inline = new PipelineStepDTO();
        inline.setOrder(1);
        inline.setStepType("build");
        inline.setStepName("内联构建");
        assertEquals(3600, service.resolveSteps(Arrays.asList(inline)).get(0).getTimeoutSeconds());
    }

    private static PipelineStepDTO ref(int order, Long defId) {
        PipelineStepDTO step = new PipelineStepDTO();
        step.setOrder(order);
        step.setStepTemplateId(defId);
        step.setEnabled(true);
        return step;
    }

    private static PipelineStepDef def(Long id, String name, String type) {
        PipelineStepDef def = new PipelineStepDef();
        def.setId(id);
        def.setName(name);
        def.setStepType(type);
        return def;
    }
}
