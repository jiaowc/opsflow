package com.opsflow.service.impl;

import com.opsflow.api.dto.PipelineStepDefDTO;
import com.opsflow.common.exception.BusinessException;
import com.opsflow.dao.mapper.PipelineStepDefMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 保存「测试」「代码扫描」步骤定义时的校验，文案与前端一致（quality-steps-api.md §4）。
 */
@ExtendWith(MockitoExtension.class)
class PipelineStepDefServiceImplQualityStepsTest {

    @Mock
    private PipelineStepDefMapper pipelineStepDefMapper;

    @Mock
    private com.opsflow.dao.mapper.ComponentMapper componentMapper;

    private void givenComponent(long id, String type) {
        com.opsflow.dao.model.Component component = new com.opsflow.dao.model.Component();
        component.setId(id);
        component.setName("c" + id);
        component.setType(type);
        org.mockito.Mockito.lenient().when(componentMapper.selectById(id)).thenReturn(component);
    }

    @InjectMocks
    private PipelineStepDefServiceImpl service;

    private static PipelineStepDefDTO step(String type, String phase, String... kv) {
        PipelineStepDefDTO dto = new PipelineStepDefDTO();
        dto.setName("质量");
        dto.setStepType(type);
        dto.setPhase(phase);
        Map<String, String> content = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            content.put(kv[i], kv[i + 1]);
        }
        dto.setContentConfig(content);
        return dto;
    }

    private void rejected(PipelineStepDefDTO dto, String message) {
        BusinessException e = assertThrows(BusinessException.class, () -> service.create(dto));
        assertEquals(message, e.getMessage());
        verify(pipelineStepDefMapper, never()).insert(any(com.opsflow.dao.model.PipelineStepDef.class));
    }

    @Test
    void testStepNeedsCommand() {
        rejected(step("test", "ci"), "测试命令不能为空");
    }

    @Test
    void gitSourceNeedsRepo() {
        rejected(step("test", "cd", "testCommand", "pytest", "codeSource", "git"), "测试代码来源为测试仓库时，测试仓库地址不能为空");
    }

    @Test
    void sourceAndModeValues() {
        rejected(step("test", "ci", "testCommand", "x", "codeSource", "svn"), "测试代码来源只能是 workspace、git 或 none");
        rejected(step("test", "ci", "testCommand", "x", "failMode", "ignore"), "测试不通过时的处理只能是 fail 或 warn");
    }

    @Test
    void validTestStepsAreSaved() {
        service.create(step("test", "ci", "testCommand", "mvn -B test"));
        service.create(step("test", "cd", "testCommand", "pytest", "codeSource", "git",
                "testRepo", "https://git.example.com/qa/t.git", "failMode", "warn"));
        service.create(step("test", "cd", "testCommand", "newman run x", "codeSource", "none"));
        verify(pipelineStepDefMapper, org.mockito.Mockito.times(3)).insert(any(com.opsflow.dao.model.PipelineStepDef.class));
    }

    /** 联调问题 L1：接口保存时组件要存在且是 SonarQube 类型（界面下拉只列 SonarQube，接口要同样拦住） */
    @Test
    void codeScanComponentMustBeSonarQube() {
        givenComponent(6L, "gitlab");
        rejected(step("code_scan", "ci", "componentId", "6", "scanCommand", "mvn sonar:sonar"), "所选组件「c6」不是 SonarQube 组件");
        rejected(step("code_scan", "ci", "componentId", "9", "scanCommand", "mvn sonar:sonar"), "SonarQube 组件不存在，请重新选择");
        rejected(step("code_scan", "ci", "componentId", "abc", "scanCommand", "mvn sonar:sonar"), "SonarQube 组件不存在，请重新选择");
        givenComponent(7L, " SonarQube ");
        service.create(step("code_scan", "ci", "componentId", "7", "scanCommand", "mvn sonar:sonar"));
        verify(pipelineStepDefMapper).insert(any(com.opsflow.dao.model.PipelineStepDef.class));
    }

    @Test
    void codeScanNeedsComponentCommandAndCiPhase() {
        rejected(step("code_scan", "ci", "scanCommand", "mvn sonar:sonar"), "SonarQube 组件不能为空");
        rejected(step("code_scan", "ci", "componentId", "3"), "扫描命令不能为空");
        rejected(step("code_scan", "cd", "componentId", "3", "scanCommand", "mvn sonar:sonar"), "代码扫描只能放在 CI 阶段");
        givenComponent(3L, "sonarqube");
        service.create(step("code_scan", "ci", "componentId", "3", "scanCommand", "mvn sonar:sonar"));
        verify(pipelineStepDefMapper).insert(any(com.opsflow.dao.model.PipelineStepDef.class));
    }
}
