package com.opsflow.service.impl.pipeline;

import com.opsflow.dao.mapper.BuildJobStageMapper;
import com.opsflow.dao.model.BuildJobStage;
import com.opsflow.integration.pipeline.StageLogStore;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 阶段日志接口也带上步骤结果（report），日志弹窗不用再多发一次请求 */
class PipelineStageLogReportTest {

    private Map<String, Object> detailOf(BuildJobStage stage) {
        PipelineStageLogService service = new PipelineStageLogService();
        BuildJobStageMapper mapper = mock(BuildJobStageMapper.class);
        when(mapper.selectById(stage.getId())).thenReturn(stage);
        StageLogStore store = mock(StageLogStore.class);
        when(store.exists(anyString())).thenReturn(false);
        ReflectionTestUtils.setField(service, "buildJobStageMapper", mapper);
        ReflectionTestUtils.setField(service, "stageLogStore", store);
        return service.getStageLogDetail(stage.getBuildJobId(), stage.getId(), 0L);
    }

    private static BuildJobStage stage(String status, String output) {
        BuildJobStage stage = new BuildJobStage();
        stage.setId(11L);
        stage.setBuildJobId(5L);
        stage.setStepType("test");
        stage.setStatus(status);
        stage.setLogPreview("日志");
        stage.setOutputData(output);
        return stage;
    }

    @Test
    @SuppressWarnings("unchecked")
    void finishedStageLogCarriesReport() {
        Map<String, Object> detail = detailOf(stage("FAILURE", "{\"report.kind\":\"test\",\"report.failed\":\"2\"}"));
        assertEquals("test", detail.get("stepType"));
        assertEquals(2, ((Map<String, Object>) detail.get("report")).get("failed"));
    }

    @Test
    void runningStageHasNoReport() {
        assertNull(detailOf(stage("RUNNING", "{\"report.kind\":\"test\"}")).get("report"));
    }
}
